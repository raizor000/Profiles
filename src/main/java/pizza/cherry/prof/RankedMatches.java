package pizza.cherry.prof;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Последние матчи ranked competitive de с cm2news.xyz.
 * Результаты кешируются в памяти на минуту.
 */
public final class RankedMatches {
	public static final String TEMPLATE = "ranked_competitive_de";
	private static final int LIMIT = 5;
	private static final int MAX_PAGES = 12;
	private static final long FRESH_MS = 60000L;
	private static final String MATCH_API = "https://cm2news.xyz/api/profile/match/";
	private static final Map<String, State> STATES = new ConcurrentHashMap<>();
	private static final ExecutorService DETAIL_POOL = Executors.newFixedThreadPool(5, runnable -> {
		Thread thread = new Thread(runnable, "cherryprof-ranked-matches");
		thread.setDaemon(true);
		return thread;
	});

	private RankedMatches() {
	}

	public static State get(String rawNickname) {
		String nickname = normalize(rawNickname);
		if (nickname == null) {
			return new State(Status.READY, List.of(), 0L);
		}
		State state = STATES.get(nickname);
		return state != null ? state : new State(Status.IDLE, List.of(), 0L);
	}

	public static void request(String rawNickname, boolean force) {
		String nickname = normalize(rawNickname);
		if (nickname == null) {
			return;
		}
		long now = System.currentTimeMillis();
		List<Match> previous;
		synchronized (STATES) {
			State current = STATES.get(nickname);
			if (current != null) {
				if (current.status() == Status.LOADING) {
					return;
				}
				if (!force && current.updatedAt() > 0L && now - current.updatedAt() < FRESH_MS) {
					return;
				}
			}
			previous = current != null ? current.matches() : List.of();
			STATES.put(nickname, new State(Status.LOADING, previous,
					current != null ? current.updatedAt() : 0L));
		}

		List<Match> fallback = previous;
		Cm2Api.submit(() -> {
			try {
				List<Match> matches = fetch(nickname);
				STATES.put(nickname, new State(Status.READY, List.copyOf(matches), System.currentTimeMillis()));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				STATES.put(nickname, new State(Status.ERROR, fallback, 0L));
			} catch (Exception e) {
				CherryProfileClient.LOGGER.warn("Не удалось загрузить матчи ranked для {}: {}", nickname, e.toString());
				STATES.put(nickname, new State(Status.ERROR, fallback, 0L));
			}
		});
	}

	private static List<Match> fetch(String nickname) throws IOException, InterruptedException {
		String base = Cm2Api.API_URL + URLEncoder.encode(nickname, StandardCharsets.UTF_8);
		List<Match> matches = new ArrayList<>();
		String cursor = null;
		String url = base + "/extras?parts=matches";

		for (int page = 0; page < MAX_PAGES && matches.size() < LIMIT; page++) {
			JsonObject root = Cm2Api.getJson(url);
			if (root == null) {
				break;
			}
			if (!"ok".equals(optString(root, "status", ""))) {
				throw new IOException("cm2news returned an error");
			}
			JsonObject data = root.has("data") && root.get("data").isJsonObject()
					? root.getAsJsonObject("data") : null;
			if (data == null) {
				break;
			}
			JsonArray recent = data.has("recent_matches") && data.get("recent_matches").isJsonArray()
					? data.getAsJsonArray("recent_matches") : null;
			if (recent != null) {
				for (JsonElement element : recent) {
					if (element == null || !element.isJsonObject()) {
						continue;
					}
					JsonObject entry = element.getAsJsonObject();
					if (!TEMPLATE.equals(optString(entry, "template", ""))) {
						continue;
					}
					Match match = buildBasicMatch(entry);
					if (isObviousZeroDraw(match)) {
						// Матч 0:0 (нулевая строка) не учитываем и не показываем в списке.
						continue;
					}
					matches.add(match);
					if (matches.size() >= LIMIT) {
						break;
					}
				}
			}
			if (matches.size() >= LIMIT) {
				break;
			}
			boolean hasNext = optBool(data, "has_next_page", false);
			String nextCursor = optString(data, "end_cursor", null);
			if (!hasNext || nextCursor == null || nextCursor.isBlank() || nextCursor.equals(cursor)) {
				break;
			}
			cursor = nextCursor;
			url = base + "/extras?first=25&cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8);
		}
		if (matches.isEmpty()) {
			return matches;
		}
		// Список показываем сразу, не дожидаясь карточек с результатом.
		publishLoading(nickname, matches);

		List<CompletableFuture<Match>> futures = new ArrayList<>();
		for (Match match : matches) {
			futures.add(CompletableFuture.supplyAsync(() -> enrichMatch(match, nickname), DETAIL_POOL));
		}
		List<Match> detailed = new ArrayList<>();
		for (CompletableFuture<Match> future : futures) {
			try {
				Match match = future.get();
				if (match != null && !isZeroDraw(match)) {
					detailed.add(match);
				}
			} catch (InterruptedException e) {
				for (CompletableFuture<Match> pending : futures) {
					pending.cancel(true);
				}
				Thread.currentThread().interrupt();
				throw e;
			} catch (ExecutionException e) {
				// enrichMatch сам обрабатывает ошибки загрузки карточки.
			}
		}
		return detailed;
	}

	private static void publishLoading(String nickname, List<Match> matches) {
		STATES.put(nickname, new State(Status.LOADING, List.copyOf(matches), 0L));
	}

	private static boolean isObviousZeroDraw(Match match) {
		return match.kills() == 0 && match.deaths() == 0 && match.assists() == 0;
	}

	private static boolean isZeroDraw(Match match) {
		if (match == null) {
			return false;
		}
		if (match.scoreTeam1() != null && match.scoreTeam2() != null) {
			return match.scoreTeam1() == 0 && match.scoreTeam2() == 0;
		}
		// Счёт не пришёл (отменённый матч) — 0/0/0 тоже считаем 0:0 и скрываем.
		return match.kills() == 0 && match.deaths() == 0 && match.assists() == 0;
	}

	private static Match buildBasicMatch(JsonObject entry) {
		String arenaId = optString(entry, "arena_id", null);
		String map = optString(entry, "map", null);
		String date = optString(entry, "date", "");
		int kills = optInt(entry, "kills", 0);
		int deaths = optInt(entry, "deaths", 0);
		int assists = optInt(entry, "assists", 0);
		boolean finished = optBool(entry, "finished", false);
		boolean detailsAvailable = optBool(entry, "details_available", arenaId != null);
		return new Match(arenaId, map != null && !map.isBlank() ? map : "—", date,
				kills, deaths, assists, detailsAvailable, finished, false, null, null, null);
	}

	private static Match enrichMatch(Match base, String nickname) {
		String arenaId = base.arenaId();
		if (arenaId == null || arenaId.isBlank() || !base.detailsAvailable()) {
			return base;
		}
		try {
			JsonObject detailRoot = Cm2Api.getJsonCached(
					MATCH_API + URLEncoder.encode(arenaId, StandardCharsets.UTF_8));
			if (detailRoot != null && "ok".equals(optString(detailRoot, "status", ""))) {
				JsonObject detail = detailRoot.has("data") && detailRoot.get("data").isJsonObject()
						? detailRoot.getAsJsonObject("data") : null;
				if (detail != null) {
					String map = base.map();
					if (map == null || map.isBlank() || "—".equals(map)) {
						String detailMap = optString(detail, "map", null);
						if (detailMap != null && !detailMap.isBlank()) {
							map = detailMap;
						}
					}
					boolean finished = optBool(detail, "finished", base.finished());
					boolean hasResult = false;
					Integer scoreTeam1 = null;
					Integer scoreTeam2 = null;
					Boolean won = null;
					if (detail.has("score") && detail.get("score").isJsonObject()) {
						JsonObject score = detail.getAsJsonObject("score");
						Integer team1 = optInteger(score, "team1");
						Integer team2 = optInteger(score, "team2");
						if (team1 != null && team2 != null) {
							scoreTeam1 = team1;
							scoreTeam2 = team2;
							hasResult = true;
						}
					}
					String winnerTeam = optString(detail, "winner_team", null);
					if ((winnerTeam == null || winnerTeam.isBlank()) && finished
							&& scoreTeam1 != null && scoreTeam2 != null && !scoreTeam1.equals(scoreTeam2)) {
						winnerTeam = scoreTeam1 > scoreTeam2 ? "team1" : "team2";
					}
					String playerTeam = findPlayerTeam(detail, nickname);
					if (finished && playerTeam != null && winnerTeam != null && !winnerTeam.isBlank()) {
						won = winnerTeam.equalsIgnoreCase(playerTeam) ? Boolean.TRUE : Boolean.FALSE;
					}
					if (!finished) {
						won = null;
					}
					return new Match(arenaId, map != null && !map.isBlank() ? map : "—",
							base.date(), base.kills(), base.deaths(), base.assists(),
							base.detailsAvailable(), finished, hasResult, scoreTeam1, scoreTeam2, won);
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			CherryProfileClient.LOGGER.debug("Не удалось загрузить детали матча {}: {}", arenaId, e.toString());
		}
		return base;
	}

	private static String findPlayerTeam(JsonObject detail, String nickname) {
		if (detail.has("players") && detail.get("players").isJsonArray()) {
			JsonArray players = detail.getAsJsonArray("players");
			for (JsonElement element : players) {
				if (element != null && element.isJsonObject()) {
					JsonObject player = element.getAsJsonObject();
					String name = optString(player, "nickname", null);
					if (name != null && name.trim().equalsIgnoreCase(nickname)) {
						return optString(player, "team", null);
					}
				}
			}
		}
		return null;
	}

	private static String normalize(String rawNickname) {
		if (rawNickname == null) {
			return null;
		}
		String nickname = rawNickname.trim().toLowerCase(Locale.ROOT);
		return nickname.isEmpty() ? null : nickname;
	}

	private static String optString(JsonObject object, String key, String fallback) {
		if (object != null && object.has(key) && !object.get(key).isJsonNull()) {
			try {
				String value = object.get(key).getAsString();
				return value.isBlank() ? fallback : value;
			} catch (Exception e) {
				return fallback;
			}
		}
		return fallback;
	}

	private static boolean optBool(JsonObject object, String key, boolean fallback) {
		if (object != null && object.has(key) && !object.get(key).isJsonNull()) {
			try {
				return object.get(key).getAsBoolean();
			} catch (Exception e) {
				return fallback;
			}
		}
		return fallback;
	}

	private static int optInt(JsonObject object, String key, int fallback) {
		Integer value = optInteger(object, key);
		return value != null ? value : fallback;
	}

	private static Integer optInteger(JsonObject object, String key) {
		if (object != null && object.has(key) && !object.get(key).isJsonNull()) {
			try {
				return object.get(key).getAsInt();
			} catch (Exception e) {
				try {
					return Integer.parseInt(object.get(key).getAsString().trim());
				} catch (Exception ignored) {
					return null;
				}
			}
		}
		return null;
	}

	public enum Status {
		IDLE,
		LOADING,
		READY,
		ERROR
	}

	public record Match(
			String arenaId,
			String map,
			String date,
			int kills,
			int deaths,
			int assists,
			boolean detailsAvailable,
			boolean finished,
			boolean hasResult,
			Integer scoreTeam1,
			Integer scoreTeam2,
			Boolean won) {
	}

	public record State(Status status, List<Match> matches, long updatedAt) {
	}
}
