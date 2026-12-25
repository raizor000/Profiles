package pizza.cherry.prof;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Тянет данные профиля с cherry.pizza (GraphQL) и рендер скина игрока.
 * Всё выполняется в фоновом потоке, колбэки приходят НЕ в главном потоке.
 */
public final class ProfileApi {
	public static final String SITE_URL = "https://cherry.pizza";
	public static final String GRAPHQL_URL = SITE_URL + "/api/graphql";
	private static final String USER_AGENT = "Profiles/1.0 (Fabric 1.21.11)";

	private static final String QUERY = """
			query CherryProfile($username: String!) {
			  accountByNickname(nickname: $username) {
			    id
			    nickname
			    displayName
			    type
			    mmr
			    prime
			    mailSha256
			    createdAt
			    gameStats(first: 100, order: [{type: ASC}]) {
			      edges {
			        node {
			          type
			          total
			        }
			      }
			    }
			  }
			}
			""";

	/** Сколько ждём ответа cherry.pizza, прежде чем взять данные профиля с cm2news.xyz. */
	private static final Duration CHERRY_TIMEOUT = Duration.ofSeconds(4);

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private static final HttpClient CHERRY_HTTP = HttpClient.newBuilder()
			.connectTimeout(CHERRY_TIMEOUT)
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private static final ExecutorService POOL = Executors.newCachedThreadPool(runnable -> {
		Thread thread = new Thread(runnable, "cherryprof-http");
		thread.setDaemon(true);
		return thread;
	});

	private ProfileApi() {
	}

	/** Загружает профиль. Колбэк onSuccess выполняется в фоновом потоке. */
	public static void load(String rawNickname, Consumer<ProfileData> onSuccess, Consumer<String> onError) {
		String nickname = rawNickname.trim().toLowerCase(Locale.ROOT);
		if (nickname.isEmpty()) {
			onError.accept(Lang.get("cherryprof.error.emptyNick"));
			return;
		}

		POOL.execute(() -> {
			try {
				JsonObject variables = new JsonObject();
				variables.addProperty("username", nickname);

				JsonObject payload = new JsonObject();
				payload.addProperty("query", QUERY);
				payload.add("variables", variables);

				HttpRequest request = HttpRequest.newBuilder(URI.create(GRAPHQL_URL))
						.timeout(CHERRY_TIMEOUT)
						.header("Content-Type", "application/json")
						.header("Accept", "application/json")
						.header("Origin", SITE_URL)
						.header("Referer", SITE_URL + "/profile/" + nickname)
						.header("User-Agent", USER_AGENT)
						.POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
						.build();

				HttpResponse<String> response = CHERRY_HTTP.send(request,
						HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

				if (response.statusCode() != 200) {
					if (response.statusCode() >= 500 || response.statusCode() == 429) {
						CherryProfileClient.LOGGER.warn(
								"Профиль {}: cherry.pizza ответил HTTP {}, беру данные с cm2news.xyz",
								nickname, response.statusCode());
						Cm2Api.loadProfile(nickname, onSuccess, onError);
						return;
					}
					onError.accept(Lang.get("cherryprof.error.http", response.statusCode()));
					return;
				}

				onSuccess.accept(parse(response.body()));
			} catch (ProfileException e) {
				onError.accept(e.getMessage());
			} catch (IOException e) {
				// Сайт не ответил за 4 секунды (таймаут) или соединение не установилось —
				// берём данные профиля с cm2news.xyz.
				CherryProfileClient.LOGGER.warn(
						"Профиль {}: cherry.pizza не ответил за {} с ({}), беру данные с cm2news.xyz",
						nickname, CHERRY_TIMEOUT.toSeconds(), e.toString());
				Cm2Api.loadProfile(nickname, onSuccess, onError);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				onError.accept(Lang.get("cherryprof.error.interrupted"));
			} catch (Exception e) {
				CherryProfileClient.LOGGER.warn("Ошибка разбора профиля {}", nickname, e);
				onError.accept(Lang.get("cherryprof.error.parse"));
			}
		});
	}

	private static ProfileData parse(String body) throws ProfileException {
		JsonObject root = JsonParser.parseString(body).getAsJsonObject();

		if (root.has("errors") && root.getAsJsonArray("errors").size() > 0) {
			JsonObject firstError = root.getAsJsonArray("errors").get(0).getAsJsonObject();
			JsonObject extensions = firstError.has("extensions") && firstError.get("extensions").isJsonObject()
					? firstError.getAsJsonObject("extensions") : new JsonObject();
			if (extensions.has("classification")
					&& "NOT_FOUND".equals(extensions.get("classification").getAsString())) {
				throw new ProfileException(Lang.get("cherryprof.error.notFound"));
			}
			String message = firstError.has("message") ? firstError.get("message").getAsString() : "?";
			throw new ProfileException(Lang.get("cherryprof.error.site", message));
		}

		JsonObject data = root.has("data") && root.get("data").isJsonObject()
				? root.getAsJsonObject("data") : new JsonObject();
		JsonElement accountElement = data.get("accountByNickname");
		if (accountElement == null || accountElement.isJsonNull()) {
			throw new ProfileException(Lang.get("cherryprof.error.notFound"));
		}

		JsonObject account = accountElement.getAsJsonObject();
		String nickname = optString(account, "nickname", "");
		String displayName = account.has("displayName") && !account.get("displayName").isJsonNull()
				? account.get("displayName").getAsString() : null;
		String id = optString(account, "id", "");
		String accountType = optString(account, "type", "DEFAULT");
		long mmr = account.has("mmr") && !account.get("mmr").isJsonNull() ? account.get("mmr").getAsLong() : 0L;
		boolean prime = account.has("prime") && !account.get("prime").isJsonNull() && account.get("prime").getAsBoolean();

		long kills = 0;
		long deaths = 0;
		long shots = 0;
		long damage = 0;
		long bombPlants = 0;
		long bombDefuses = 0;
		long receivedDamage = 0;
		long pickups = 0;
		long playtime = 0;

		JsonObject stats = account.has("gameStats") && account.get("gameStats").isJsonObject()
				? account.getAsJsonObject("gameStats") : new JsonObject();
		JsonArray edges = stats.has("edges") && stats.get("edges").isJsonArray()
				? stats.getAsJsonArray("edges") : new JsonArray();
		for (JsonElement edge : edges) {
			if (!edge.isJsonObject()) {
				continue;
			}
			JsonElement nodeElement = edge.getAsJsonObject().get("node");
			if (nodeElement == null || !nodeElement.isJsonObject()) {
				continue;
			}
			JsonObject node = nodeElement.getAsJsonObject();
			String type = optString(node, "type", "");
			long total = node.has("total") && !node.get("total").isJsonNull() ? node.get("total").getAsLong() : 0L;

			switch (type) {
				case "kill" -> kills = total;
				case "death" -> deaths = total;
				case "shoot" -> shots = total;
				case "given_damage" -> damage = total;
				case "bomb_plant" -> bombPlants = total;
				case "bomb_defuse" -> bombDefuses = total;
				case "received_damage" -> receivedDamage = total;
				case "pickup_item" -> pickups = total;
				case "playtime" -> playtime = total;
				default -> {
				}
			}
		}

		Instant registeredAt = null;
		String createdAt = optString(account, "createdAt", "");
		if (!createdAt.isEmpty()) {
			try {
				registeredAt = Instant.parse(createdAt);
			} catch (Exception ignored) {
				// дата приходит не в ISO — просто не покажем её
			}
		}

		String mailSha256 = optString(account, "mailSha256", "");

		return new ProfileData(id, nickname, displayName, accountType, mmr, prime, kills, deaths, shots, damage,
				bombPlants, bombDefuses, receivedDamage, pickups, playtime, registeredAt,
				mailSha256.isBlank() ? null : mailSha256);
	}

	private static String optString(JsonObject object, String key, String fallback) {
		if (!object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		return object.get(key).getAsString();
	}

	/** Скачивает PNG по ссылке (аватар Gravatar с сайта профиля). */
	public static void loadImage(String url, Consumer<byte[]> onSuccess, Consumer<String> onError) {
		POOL.execute(() -> {
			try {
				HttpRequest request = HttpRequest.newBuilder(URI.create(url))
						.timeout(Duration.ofSeconds(20))
						.header("Accept", "image/png,image/*")
						.header("User-Agent", USER_AGENT)
						.GET()
						.build();

				HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
				if (response.statusCode() != 200 || response.body().length == 0) {
					onError.accept(Lang.get("cherryprof.error.http", response.statusCode()));
					return;
				}
				onSuccess.accept(response.body());
			} catch (Exception e) {
				CherryProfileClient.LOGGER.warn("Не удалось скачать аватар {}", url, e);
				onError.accept(Lang.get("cherryprof.error.image"));
			}
		});
	}

	/** Ошибка, текст которой можно показать игроку как есть. */
	private static final class ProfileException extends Exception {
		ProfileException(String message) {
			super(message);
		}
	}
}
