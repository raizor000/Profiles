package pizza.cherry.prof;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Тянет клан и страну с cm2news.xyz. Колбэки приходят НЕ в главном потоке.
 * Если профиля на cm2news нет, onSuccess получает null — это не ошибка.
 */
public final class Cm2Api {
	public static final String API_URL = "https://cm2news.xyz/api/player_profile/";
	private static final String USER_AGENT = "Profiles/1.0 (Fabric 1.21.11)";

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private static final ExecutorService POOL = Executors.newCachedThreadPool(runnable -> {
		Thread thread = new Thread(runnable, "cherryprof-cm2");
		thread.setDaemon(true);
		return thread;
	});
	/** Короткий кэш ответов: окно PO и список матчей часто просят одну и ту же карточку. */
	private static final long JSON_TTL_MS = 5L * 60L * 1000L;
	private static final int JSON_CACHE_LIMIT = 256;
	private static final Map<String, CachedJson> JSON_CACHE = new ConcurrentHashMap<>();
	private static final Map<String, CompletableFuture<JsonObject>> IN_FLIGHT = new ConcurrentHashMap<>();

	private Cm2Api() {
	}

	public static void load(String rawNickname, Consumer<PlayerExtra> onSuccess, Consumer<String> onError) {
		String nickname = rawNickname.trim().toLowerCase(Locale.ROOT);
		if (nickname.isEmpty()) {
			onSuccess.accept(null);
			return;
		}

		POOL.execute(() -> {
			try {
				String url = API_URL + URLEncoder.encode(nickname, StandardCharsets.UTF_8);

				HttpRequest request = HttpRequest.newBuilder(URI.create(url))
						.timeout(Duration.ofSeconds(15))
						.header("Accept", "application/json")
						.header("User-Agent", USER_AGENT)
						.GET()
						.build();

				HttpResponse<String> response = HTTP.send(request,
						HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

				if (response.statusCode() == 404) {
					onSuccess.accept(null);
					return;
				}
				if (response.statusCode() != 200) {
					onError.accept("HTTP " + response.statusCode());
					return;
				}

				onSuccess.accept(parse(response.body()));
			} catch (java.io.IOException e) {
				CherryProfileClient.LOGGER.warn("Не удалось загрузить клан и страну для {}", nickname, e);
				onError.accept("Нет соединения с cm2news.xyz");
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				onError.accept("Загрузка прервана");
			} catch (Exception e) {
				CherryProfileClient.LOGGER.warn("Ошибка разбора ответа cm2news для {}", nickname, e);
				onError.accept("Не удалось прочитать ответ cm2news");
			}
		});
	}

	/**
	 * Загружает данные профиля с cm2news.xyz. Используется как резервный источник,
	 * если cherry.pizza не ответил вовремя. Колбэки приходят НЕ в главном потоке.
	 */
	public static void loadProfile(String rawNickname, Consumer<ProfileData> onSuccess, Consumer<String> onError) {
		String nickname = rawNickname.trim().toLowerCase(Locale.ROOT);
		if (nickname.isEmpty()) {
			onError.accept(Lang.get("cherryprof.error.emptyNick"));
			return;
		}

		POOL.execute(() -> {
			try {
				String url = API_URL + URLEncoder.encode(nickname, StandardCharsets.UTF_8);
				JsonObject root = getJson(url);
				ProfileData profile = root == null ? null : parseProfile(root, nickname);
				if (profile == null) {
					onError.accept(Lang.get("cherryprof.error.fallback.notFound"));
					return;
				}
				CherryProfileClient.LOGGER.info("Профиль {}: данные взяты с cm2news.xyz", nickname);
				onSuccess.accept(profile);
			} catch (java.io.IOException e) {
				CherryProfileClient.LOGGER.warn("Не удалось загрузить профиль {} с cm2news.xyz", nickname, e);
				onError.accept(Lang.get("cherryprof.error.fallback.noConnection"));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				onError.accept(Lang.get("cherryprof.error.interrupted"));
			} catch (Exception e) {
				CherryProfileClient.LOGGER.warn("Ошибка разбора профиля {} с cm2news.xyz", nickname, e);
				onError.accept(Lang.get("cherryprof.error.parse"));
			}
		});
	}

	/** Выполняет задачу в общем пуле запросов к cm2news. */
	static void submit(Runnable task) {
		POOL.execute(task);
	}

	/** GET JSON с cm2news. При 404 возвращает null, при других ошибках бросает IOException. */
	static JsonObject getJson(String url) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(15))
				.header("Accept", "application/json")
				.header("User-Agent", USER_AGENT)
				.GET()
				.build();

		HttpResponse<String> response = HTTP.send(request,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() == 404) {
			return null;
		}
		if (response.statusCode() != 200) {
			throw new IOException("HTTP " + response.statusCode());
		}

		JsonElement parsed = JsonParser.parseString(response.body());
		return parsed != null && parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
	}

	/**
	 * То же, что {@link #getJson(String)}, но с коротким общим кэшем и склейкой
	 * одновременных запросов одного URL. Окно PO и список последних матчей
	 * запрашивают одни и те же карточки — второй запрос получает готовый ответ.
	 */
	static JsonObject getJsonCached(String url) throws IOException, InterruptedException {
		long now = System.currentTimeMillis();
		CachedJson cached = JSON_CACHE.get(url);
		if (cached != null && now - cached.at() >= 0L && now - cached.at() < JSON_TTL_MS) {
			return cached.value();
		}

		CompletableFuture<JsonObject> mine = new CompletableFuture<>();
		CompletableFuture<JsonObject> running = IN_FLIGHT.putIfAbsent(url, mine);
		if (running != null) {
			return waitFor(running);
		}

		try {
			JsonObject value = getJson(url);
			if (shouldCache(value)) {
				if (JSON_CACHE.size() >= JSON_CACHE_LIMIT) {
					JSON_CACHE.clear();
				}
				JSON_CACHE.put(url, new CachedJson(value, System.currentTimeMillis()));
			}
			mine.complete(value);
			return value;
		} catch (IOException | RuntimeException e) {
			mine.completeExceptionally(e);
			throw e;
		} catch (InterruptedException e) {
			mine.completeExceptionally(e);
			Thread.currentThread().interrupt();
			throw e;
		} finally {
			IN_FLIGHT.remove(url, mine);
		}
	}

	private static boolean shouldCache(JsonObject value) {
		if (value == null) {
			return false;
		}
		JsonElement data = value.get("data");
		if (data != null && data.isJsonObject()) {
			JsonElement finished = data.getAsJsonObject().get("finished");
			if (finished != null && finished.isJsonPrimitive()) {
				try {
					return finished.getAsBoolean();
				} catch (Exception ignored) {
					// Не булево поле — считаем ответ кэшируемым.
				}
			}
		}
		return true;
	}

	private static JsonObject waitFor(CompletableFuture<JsonObject> future)
			throws IOException, InterruptedException {
		try {
			return future.get();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw e;
		} catch (ExecutionException e) {
			Throwable cause = e.getCause();
			if (cause instanceof IOException io) {
				throw io;
			}
			if (cause instanceof InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw interrupted;
			}
			if (cause instanceof RuntimeException runtime) {
				throw runtime;
			}
			throw new IOException(cause);
		}
	}

	private record CachedJson(JsonObject value, long at) {
	}

	/** Разбирает ответ cm2news в профиль для карточки. */
	private static ProfileData parseProfile(JsonObject root, String fallbackNickname) {
		if (!"ok".equals(optString(root, "status", ""))) {
			return null;
		}
		JsonObject data = root.has("data") && root.get("data").isJsonObject()
				? root.getAsJsonObject("data") : null;
		if (data == null) {
			return null;
		}
		JsonObject stats = data.has("stats") && data.get("stats").isJsonObject()
				? data.getAsJsonObject("stats") : new JsonObject();
		JsonObject game = data.has("game_stats") && data.get("game_stats").isJsonObject()
				? data.getAsJsonObject("game_stats") : new JsonObject();

		String accountId = optString(data, "account_id", optString(data, "id", ""));
		String nickname = optString(data, "nickname", fallbackNickname);
		String displayName = optString(data, "display_name", null);
		String accountType = optString(stats, "status", "");
		if (accountType.isBlank()) {
			accountType = roleFromTypes(data);
		}
		if (accountType.isBlank()) {
			accountType = "DEFAULT";
		}

		long mmr = optLong(data, "mmr", optLong(stats, "mmr", optLong(stats, "elo", 0L)));
		boolean prime = optBoolean(data, "prime", optBoolean(stats, "prime", false));

		long kills = stat(game, stats, "kill", "kills");
		long deaths = stat(game, stats, "death", "deaths");
		long shots = stat(game, stats, "shoot", "shoots");
		long damage = stat(game, stats, "given_damage", "given_damage");
		long bombPlants = stat(game, stats, "bomb_plant", "bombs_planted");
		long bombDefuses = stat(game, stats, "bomb_defuse", "bombs_defused");
		long receivedDamage = stat(game, stats, "received_damage", "received_damage");
		long pickups = stat(game, stats, "pickup_item", "items_picked_up");
		long playtimeMinutes = optLong(game, "playtime", -1L);
		if (playtimeMinutes < 0) {
			playtimeMinutes = Math.round(optDouble(stats, "playtime_hours", 0.0) * 60.0);
		}

		Instant registeredAt = null;
		String createdAt = optString(data, "created_at", null);
		if (createdAt != null) {
			try {
				registeredAt = Instant.parse(createdAt);
			} catch (Exception ignored) {
				// дата не в ISO — попробуем короткий формат из stats
			}
		}
		if (registeredAt == null) {
			String shortDate = optString(stats, "created_at", null);
			if (shortDate != null) {
				try {
					registeredAt = LocalDate.parse(shortDate, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
							.atStartOfDay(ZoneId.systemDefault()).toInstant();
				} catch (Exception ignored) {
					// дата не критична для карточки
				}
			}
		}

		String mailSha256 = optString(data, "mailSha256", optString(data, "mail_sha256", null));

		return new ProfileData(accountId, nickname, displayName, accountType, mmr, prime, kills, deaths, shots,
				damage, bombPlants, bombDefuses, receivedDamage, pickups, playtimeMinutes, registeredAt,
				mailSha256);
	}

	/** Роль из списка account_types, если в stats.status её нет. */
	private static String roleFromTypes(JsonObject data) {
		JsonElement types = data.has("account_types") && data.get("account_types").isJsonArray()
				? data.get("account_types") : data.get("types");
		if (types == null || !types.isJsonArray()) {
			return "";
		}
		boolean moderator = false;
		for (JsonElement element : types.getAsJsonArray()) {
			if (element == null || !element.isJsonPrimitive()) {
				continue;
			}
			String type = element.getAsString();
			if ("ADMIN".equalsIgnoreCase(type) || "OWNER".equalsIgnoreCase(type)) {
				return "ADMIN";
			}
			if ("MODERATOR".equalsIgnoreCase(type)) {
				moderator = true;
			}
		}
		return moderator ? "MODERATOR" : "";
	}

	private static long stat(JsonObject game, JsonObject stats, String gameKey, String statsKey) {
		long value = optLong(game, gameKey, Long.MIN_VALUE);
		if (value != Long.MIN_VALUE) {
			return value;
		}
		return optLong(stats, statsKey, 0L);
	}

	private static long optLong(JsonObject object, String key, long fallback) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		try {
			return object.get(key).getAsLong();
		} catch (Exception ignored) {
			return fallback;
		}
	}

	private static double optDouble(JsonObject object, String key, double fallback) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		try {
			return object.get(key).getAsDouble();
		} catch (Exception ignored) {
			return fallback;
		}
	}

	private static boolean optBoolean(JsonObject object, String key, boolean fallback) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		try {
			return object.get(key).getAsBoolean();
		} catch (Exception ignored) {
			return fallback;
		}
	}

	private static PlayerExtra parse(String body) {
		JsonObject root = JsonParser.parseString(body).getAsJsonObject();
		if (!"ok".equals(optString(root, "status", ""))) {
			return null;
		}

		JsonObject data = root.has("data") && root.get("data").isJsonObject()
				? root.getAsJsonObject("data") : new JsonObject();
		JsonObject info = data.has("player_info") && data.get("player_info").isJsonObject()
				? data.getAsJsonObject("player_info") : new JsonObject();

		// Рамка аватара.
		String frameUrl = null;
		JsonElement frameElement = data.get("avatar_frame");
		if (frameElement != null && frameElement.isJsonObject()) {
			frameUrl = absoluteUrl(optString(frameElement.getAsJsonObject(), "url", null));
		}

		// Фон карточки.
		String backgroundUrl = null;
		String backgroundPosterUrl = null;
		String backgroundKind = null;
		Integer backgroundDim = null;
		Boolean backgroundGlass = null;
		Float backgroundGlassBlur = null;
		Integer backgroundGlassOpacity = null;
		JsonElement bgElement = data.get("profile_background");
		if (bgElement != null && bgElement.isJsonObject()) {
			JsonObject bg = bgElement.getAsJsonObject();
			backgroundUrl = absoluteUrl(optString(bg, "source", null));
			backgroundPosterUrl = absoluteUrl(optString(bg, "poster", null));
			backgroundKind = optString(bg, "kind", null);
			if (bg.has("dim") && !bg.get("dim").isJsonNull()) {
				backgroundDim = bg.get("dim").getAsInt();
			}
			if (bg.has("glass") && !bg.get("glass").isJsonNull()) {
				backgroundGlass = bg.get("glass").getAsBoolean();
			}
			if (bg.has("glass_blur") && !bg.get("glass_blur").isJsonNull()) {
				backgroundGlassBlur = bg.get("glass_blur").getAsFloat();
			}
			if (bg.has("glass_opacity") && !bg.get("glass_opacity").isJsonNull()) {
				backgroundGlassOpacity = bg.get("glass_opacity").getAsInt();
			}
		}

		String clanName = null;
		JsonElement clanElement = info.get("clan");
		if (clanElement != null && clanElement.isJsonObject()) {
			clanName = optString(clanElement.getAsJsonObject(), "name", null);
		}

		// Страна лежит в player_info; верхнее поле country у сайта всегда пустое.
		String country = optString(info, "country", null);
		if (country == null) {
			country = optString(data, "country", null);
		}

		return new PlayerExtra(clanName, optString(info, "clan_role", null),
				country, optString(info, "role", null),
				frameUrl, backgroundUrl, backgroundPosterUrl, backgroundKind, backgroundDim,
				backgroundGlass, backgroundGlassBlur, backgroundGlassOpacity);
	}

	private static String absoluteUrl(String path) {
		if (path == null || path.isBlank()) {
			return null;
		}
		if (path.startsWith("http://") || path.startsWith("https://")) {
			return path;
		}
		if (path.startsWith("/")) {
			return "https://cm2news.xyz" + path;
		}
		return "https://cm2news.xyz/" + path;
	}

	private static String optString(JsonObject object, String key, String fallback) {
		if (!object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		String value = object.get(key).getAsString();
		return value.isBlank() ? fallback : value;
	}
}
