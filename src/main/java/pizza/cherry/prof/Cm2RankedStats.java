package pizza.cherry.prof;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Статистика игрока именно на рейтинге (PO) с cm2news.xyz: убийства, смерти,
 * ADR (средний урон за раунд), время в ranked-матчах и их число. Сайт не отдаёт
 * готовых сумм по режиму, поэтому мод сам проходит историю матчей cm2news и
 * складывает только {@code ranked_competitive_de}; длительность, урон игрока и
 * число раундов (сумма счёта) каждого матча берутся из его карточки на cm2news.
 * Готовые суммы кешируются в памяти и на диске
 * ({@code %LOCALAPPDATA%\Profiles\ranked_stats.json}).
 */
public final class Cm2RankedStats {
	private static final String MATCH_API = "https://cm2news.xyz/api/profile/match/";
	private static final int PAGE_SIZE = 100;
	private static final int MAX_PAGES = 300;
	private static final int DETAIL_THREADS = 8;
	private static final int DETAIL_ATTEMPTS = 2;
	/** Сколько хранить готовые суммы, пока игрок не нажал R. */
	private static final long FRESH_MS = 30L * 60L * 1000L;
	/** Устаревший кэш всё ещё показываем мгновенно, пока в фоне идёт обновление. */
	private static final long STALE_SHOW_MS = 24L * 60L * 60L * 1000L;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Object DISK_LOCK = new Object();
	private static final Map<String, State> STATES = new ConcurrentHashMap<>();
	private static final Map<String, DiskEntry> DISK = new ConcurrentHashMap<>();
	private static final ExecutorService DETAIL_POOL = Executors.newFixedThreadPool(DETAIL_THREADS, runnable -> {
		Thread thread = new Thread(runnable, "cherryprof-ranked-detail");
		thread.setDaemon(true);
		return thread;
	});
	private static boolean diskLoaded;

	private Cm2RankedStats() {
	}

	public static State get(String rawNickname) {
		String nickname = normalize(rawNickname);
		if (nickname == null) {
			return new State(Status.READY, null, 0L, 0, 0, 0);
		}
		State state = STATES.get(nickname);
		if (state != null) {
			return state;
		}
		loadDisk();
		DiskEntry entry = DISK.get(nickname);
		if (entry != null && (isFresh(entry.at(), System.currentTimeMillis())
				|| isShowableStale(entry.at(), System.currentTimeMillis()))) {
			State ready = new State(Status.READY, entry.stats(), entry.at(), 0, 0, 0);
			STATES.putIfAbsent(nickname, ready);
			State raced = STATES.get(nickname);
			return raced != null ? raced : ready;
		}
		return new State(Status.IDLE, null, 0L, 0, 0, 0);
	}

	public static void request(String rawNickname, boolean force) {
		String nickname = normalize(rawNickname);
		if (nickname == null) {
			return;
		}
		long now = System.currentTimeMillis();
		Stats previous;
		loadDisk();
		DiskEntry disk = DISK.get(nickname);
		synchronized (STATES) {
			State current = STATES.get(nickname);
			if (current != null) {
				if (current.status() == Status.LOADING) {
					return;
				}
				boolean fresh = current.updatedAt() > 0L && isFresh(current.updatedAt(), now);
				if (!force && fresh) {
					return;
				}
			}
			if (!force && disk != null && isFresh(disk.at(), now)
					&& (current == null || disk.at() >= current.updatedAt())) {
				STATES.put(nickname, new State(Status.READY, disk.stats(), disk.at(), 0, 0, 0));
				return;
			}
			previous = current != null ? current.stats() : (disk != null ? disk.stats() : null);
			long previousAt = current != null ? current.updatedAt()
					: (disk != null ? disk.at() : 0L);
			STATES.put(nickname, new State(Status.LOADING, previous, previousAt, 0, 0, 0));
		}

		Cm2Api.submit(() -> {
			try {
				Stats stats = fetch(nickname, previous);
				long finishedAt = System.currentTimeMillis();
				STATES.put(nickname, new State(Status.READY, stats, finishedAt, 0, 0, 0));
				if (stats.complete()) {
					storeDisk(nickname, stats, finishedAt);
				}
				CherryProfileClient.LOGGER.info(
						"Статистика PO {} с cm2news: убийств {}, смертей {}, K/D {}, ADR {}, урон {}, раундов {}, время {} мин, матчей {}{}",
						nickname, stats.kills(), stats.deaths(),
						String.format(Locale.ROOT, "%.2f", stats.kd()),
						String.format(Locale.ROOT, "%.1f", stats.adr()),
						stats.damage(), stats.rounds(),
						Math.round(stats.playtimeSeconds() / 60.0), stats.matches(),
						stats.complete() ? "" : " (неполные данные)");
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				STATES.put(nickname, new State(Status.ERROR, previous, 0L, 0, 0, 0));
			} catch (Exception e) {
				CherryProfileClient.LOGGER.warn("Не удалось загрузить статистику PO для {}: {}",
						nickname, e.toString());
				STATES.put(nickname, new State(Status.ERROR, previous, 0L, 0, 0, 0));
			}
		});
	}

	/** Сбрасывает незавершённую загрузку, например при выходе из мира. */
	private static Stats fetch(String nickname, Stats previous) throws IOException, InterruptedException {
		String base = Cm2Api.API_URL + URLEncoder.encode(nickname, StandardCharsets.UTF_8);
		String extrasUrl = base + "/extras?parts=matches&first=" + PAGE_SIZE;
		JsonObject firstPage = Cm2Api.getJson(extrasUrl);
		if (firstPage == null || !"ok".equals(optString(firstPage, "status", ""))) {
			throw new IOException("cm2news не знает игрока " + nickname);
		}
		byte[] token = cursorToken(firstPage);

		boolean complete = true;
		int pages = 0;
		List<RankedEntry> ranked = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		long offset = 0L;
		long partialKills = 0L;
		long partialDeaths = 0L;
		long partialMatches = 0L;

		for (int page = 0; page < MAX_PAGES; page++) {
			JsonObject root;
			if (page == 0) {
				root = firstPage;
			} else {
				String cursor = encodeCursor(token, offset);
				root = Cm2Api.getJson(extrasUrl + "&cursor="
						+ URLEncoder.encode(cursor, StandardCharsets.UTF_8));
			}
			if (root == null || !"ok".equals(optString(root, "status", ""))) {
				throw new IOException("cm2news вернул ошибку на странице " + (page + 1));
			}
			JsonObject data = object(root, "data");
			if (data == null) {
				throw new IOException("cm2news вернул пустой ответ на странице " + (page + 1));
			}
			JsonArray recent = array(data, "recent_matches");
			int rawEntries = recent != null ? recent.size() : 0;
			if (recent != null) {
				for (JsonElement element : recent) {
					if (element == null || !element.isJsonObject()) {
						continue;
					}
					JsonObject entry = element.getAsJsonObject();
					String arenaId = optString(entry, "arena_id", null);
					String dedupKey = arenaId != null ? arenaId : entry.toString();
					if (!seen.add(dedupKey)) {
						continue;
					}
					if (!RankedMatches.TEMPLATE.equals(optString(entry, "template", ""))) {
						continue;
					}
					if (!optBool(entry, "finished", true)) {
						continue;
					}
					int entryKills = (int) Math.max(0L, Math.min(Integer.MAX_VALUE,
							optLong(entry, "kills", 0L)));
					int entryDeaths = (int) Math.max(0L, Math.min(Integer.MAX_VALUE,
							optLong(entry, "deaths", 0L)));
					int entryAssists = (int) Math.max(0L, Math.min(Integer.MAX_VALUE,
							optLong(entry, "assists", 0L)));
					boolean details = optBool(entry, "details_available", arenaId != null);
					RankedEntry rankedEntry = new RankedEntry(arenaId, details,
							optString(entry, "map", null), optString(entry, "date", ""),
							entryKills, entryDeaths, entryAssists);
					ranked.add(rankedEntry);
					if (!isLikelyZeroDraw(rankedEntry)) {
						partialKills += entryKills;
						partialDeaths += entryDeaths;
						partialMatches++;
					}
				}
			}
			pages++;
			if (partialMatches > 0L) {
				publishLoading(nickname,
						new Stats(partialKills, partialDeaths, 0L, 0L, 0L, partialMatches, false),
						pages, 0, 0);
			}
			boolean hasNext = optBool(data, "has_next_page", false);
			String nextCursor = optString(data, "end_cursor", null);
			Long nextOffset = cursorOffset(nextCursor);
			boolean next = hasNext && nextCursor != null && !nextCursor.isBlank()
					&& (nextOffset == null || nextOffset > offset);
			if (rawEntries == 0 || !next) {
				break;
			}
			offset = nextOffset != null ? nextOffset : offset + PAGE_SIZE;
			if (page + 1 >= MAX_PAGES) {
				complete = false;
			}
		}

		Map<String, MatchBrief> known = previous != null && previous.complete()
				? knownBriefs(previous) : Map.of();

		long kills = 0L;
		long deaths = 0L;
		long damage = 0L;
		long rounds = 0L;
		long matches = 0L;
		long playtimeSeconds = 0L;
		List<MatchBrief> briefs = new ArrayList<>();
		List<RankedEntry> withDetails = new ArrayList<>();
		for (RankedEntry entry : ranked) {
			if (entry.arenaId() != null && !entry.arenaId().isBlank() && entry.detailsAvailable()) {
				MatchBrief cached = known.get(entry.arenaId());
				if (cached != null && cached.kills() == entry.kills()
						&& cached.deaths() == entry.deaths()
						&& cached.assists() == entry.assists()) {
					// Детали этого матча уже есть в прошлом полном скане — не запрашиваем снова.
					long cachedDamage = Math.max(0L, cached.damage());
					long cachedRounds = Math.max(0L, cached.rounds());
					long cachedDuration = Math.max(0L, cached.durationSeconds());
					damage += cachedDamage;
					rounds += cachedRounds;
					playtimeSeconds += cachedDuration;
					kills += entry.kills();
					deaths += entry.deaths();
					matches++;
					briefs.add(new MatchBrief(entry.arenaId(),
							entry.map() != null ? entry.map() : cached.map(),
							!entry.date().isBlank() ? entry.date() : cached.date(),
							entry.kills(), entry.deaths(), entry.assists(),
							cachedDamage, cachedRounds, cachedDuration));
					if (cachedRounds <= 0L) {
						complete = false;
					}
				} else {
					withDetails.add(entry);
				}
			} else {
				complete = false;
				if (isLikelyZeroDraw(entry)) {
					continue;
				}
				kills += entry.kills();
				deaths += entry.deaths();
				matches++;
				briefs.add(new MatchBrief(entry.arenaId(), entry.map(), entry.date(), entry.kills(),
						entry.deaths(), entry.assists(), 0L, 0L, 0L));
			}
		}

		int total = withDetails.size();
		int done = 0;
		publishLoading(nickname,
				new Stats(kills, deaths, damage, rounds, playtimeSeconds, matches, false),
				pages, done, total);
		if (!withDetails.isEmpty()) {
			CompletionService<DetailOutcome> completion = new ExecutorCompletionService<>(DETAIL_POOL);
			List<Future<DetailOutcome>> futures = new ArrayList<>();
			for (RankedEntry entry : withDetails) {
				futures.add(completion.submit(
						() -> new DetailOutcome(entry, fetchDetail(nickname, entry.arenaId()))));
			}
			try {
				for (int i = 0; i < futures.size(); i++) {
					Future<DetailOutcome> future = completion.take();
					DetailOutcome outcome = null;
					try {
						outcome = future.get();
					} catch (ExecutionException e) {
						outcome = null;
					}
					if (outcome != null && outcome.detail() != null) {
						RankedEntry entry = outcome.entry();
						Detail detail = outcome.detail();
						if (isZeroDraw(entry, detail)) {
							// Счёт 0:0 (в том числе без счёта, но с нулевой строкой) — матч не учитываем и не показываем в списке.
						} else {
							playtimeSeconds += detail.durationSeconds();
							if (detail.damage() >= 0L) {
								damage += detail.damage();
							} else {
								complete = false;
							}
							if (detail.rounds() > 0L) {
								rounds += detail.rounds();
							} else {
								complete = false;
							}
							kills += entry.kills();
							deaths += entry.deaths();
							matches++;
							briefs.add(new MatchBrief(entry.arenaId(), entry.map(), entry.date(),
									entry.kills(), entry.deaths(), entry.assists(),
									Math.max(0L, detail.damage()),
									Math.max(0L, detail.rounds()),
									Math.max(0L, detail.durationSeconds())));
						}
					} else {
						complete = false;
						if (outcome != null && !isLikelyZeroDraw(outcome.entry())) {
							RankedEntry entry = outcome.entry();
							kills += entry.kills();
							deaths += entry.deaths();
							matches++;
							briefs.add(new MatchBrief(entry.arenaId(), entry.map(), entry.date(),
									entry.kills(), entry.deaths(), entry.assists(), 0L, 0L, 0L));
						}
					}
					done++;
					publishLoading(nickname,
							new Stats(kills, deaths, damage, rounds, playtimeSeconds, matches, false),
							pages, done, total);
				}
			} catch (InterruptedException e) {
				for (Future<DetailOutcome> future : futures) {
					future.cancel(true);
				}
				throw e;
			}
		}
		return new Stats(kills, deaths, damage, rounds, playtimeSeconds, matches, complete, briefs);
	}

	private static Map<String, MatchBrief> knownBriefs(Stats previous) {
		Map<String, MatchBrief> known = new HashMap<>();
		for (MatchBrief brief : previous.briefs()) {
			if (brief == null || brief.arenaId() == null || brief.arenaId().isBlank()) {
				continue;
			}
			known.putIfAbsent(brief.arenaId(), brief);
		}
		return known;
	}

	private static boolean isLikelyZeroDraw(RankedEntry entry) {
		return entry.kills() == 0 && entry.deaths() == 0 && entry.assists() == 0;
	}

	/**
	 * Матч 0:0: счёт 0:0 или счёт не пришёл, но строка игрока полностью нулевая
	 * (такие отменённые/пустые матчи cm2news тоже отдаёт с пустым счётом).
	 */
	private static boolean isZeroDraw(RankedEntry entry, Detail detail) {
		if (detail == null) {
			return isLikelyZeroDraw(entry);
		}
		return detail.rounds() == 0L || (detail.rounds() < 0L && isLikelyZeroDraw(entry));
	}

	/**
	 * Карточка матча: длительность для игрока, его урон и число раундов.
	 * Урон {@code -1}, если игрока нет в карточке; {@code null}, если карточка не открылась.
	 */
	private static Detail fetchDetail(String nickname, String arenaId) throws InterruptedException {
		IOException last = null;
		for (int attempt = 0; attempt < DETAIL_ATTEMPTS; attempt++) {
			try {
				JsonObject root = Cm2Api.getJsonCached(
						MATCH_API + URLEncoder.encode(arenaId, StandardCharsets.UTF_8));
				if (root == null) {
					last = new IOException("404");
					continue;
				}
				JsonObject data = object(root, "data");
				if (data == null) {
					last = new IOException("нет data");
					continue;
				}
				Long matchDuration = optLong(data, "duration_seconds");
				Long playerDuration = null;
				long playerDamage = -1L;
				JsonArray players = array(data, "players");
				if (players != null) {
					for (JsonElement element : players) {
						if (element == null || !element.isJsonObject()) {
							continue;
						}
						JsonObject player = element.getAsJsonObject();
						if (nickname.equalsIgnoreCase(optString(player, "nickname", ""))) {
							playerDuration = optLong(player, "duration_seconds");
							Long damageValue = optLong(player, "damage");
							playerDamage = damageValue != null ? Math.max(0L, damageValue) : -1L;
							break;
						}
					}
				}
				long duration;
				if (playerDuration != null && playerDuration > 0L) {
					duration = playerDuration;
				} else if (matchDuration != null && matchDuration > 0L) {
					duration = matchDuration;
				} else {
					duration = 0L;
				}
				long rounds;
				boolean hasScore = false;
				JsonObject score = object(data, "score");
				if (score != null) {
					Long team1 = optLong(score, "team1");
					Long team2 = optLong(score, "team2");
					if (team1 != null && team2 != null && team1 >= 0L && team2 >= 0L) {
						rounds = team1 + team2;
						hasScore = true;
					} else {
						rounds = -1L;
					}
				} else {
					rounds = -1L;
				}
				if (!hasScore) {
					rounds = -1L;
				}
				return new Detail(duration, playerDamage, rounds);
			} catch (IOException e) {
				last = e;
			}
		}
		if (last != null) {
			CherryProfileClient.LOGGER.warn("Не удалось открыть карточку матча {} для {}: {}",
					arenaId, nickname, last.toString());
		}
		return null;
	}

	private static void publishLoading(String nickname, Stats partial,
			int pages, int detailsDone, int detailsTotal) {
		STATES.put(nickname, new State(Status.LOADING, partial, 0L, pages, detailsDone, detailsTotal));
	}

	private static boolean isFresh(long at, long now) {
		return at > 0L && now - at >= 0L && now - at < FRESH_MS;
	}

	private static boolean isShowableStale(long at, long now) {
		return at > 0L && now - at >= 0L && now - at < STALE_SHOW_MS;
	}

	private static byte[] cursorToken(JsonObject root) {
		JsonObject data = object(root, "data");
		String cursor = data != null ? optString(data, "end_cursor", null) : null;
		if (cursor != null) {
			try {
				byte[] decoded = Base64.getDecoder().decode(cursor);
				if (decoded.length >= 16) {
					byte[] token = new byte[16];
					System.arraycopy(decoded, 0, token, 0, 16);
					return token;
				}
			} catch (Exception ignored) {
				// Возьмём случайную основу курсора.
			}
		}
		byte[] token = new byte[16];
		ThreadLocalRandom.current().nextBytes(token);
		return token;
	}

	/** Курсор cm2news: 16 байт идентификатора и номер страницы (смещение) в конце. */
	private static String encodeCursor(byte[] token, long offset) {
		byte[] cursor = new byte[24];
		System.arraycopy(token, 0, cursor, 0, Math.min(16, token.length));
		for (int i = 0; i < 8; i++) {
			cursor[23 - i] = (byte) ((offset >>> (8 * i)) & 0xFFL);
		}
		return Base64.getEncoder().encodeToString(cursor);
	}

	private static Long cursorOffset(String cursor) {
		if (cursor == null) {
			return null;
		}
		try {
			byte[] decoded = Base64.getDecoder().decode(cursor);
			if (decoded.length < 8) {
				return null;
			}
			long offset = 0L;
			for (int i = 0; i < 8; i++) {
				offset = (offset << 8) | (decoded[decoded.length - 8 + i] & 0xFFL);
			}
			return offset >= 0L ? offset : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static Path diskPath() {
		return ProfileStore.resolve("ranked_stats.json");
	}

	private static void loadDisk() {
		if (diskLoaded) {
			return;
		}
		synchronized (DISK_LOCK) {
			if (diskLoaded) {
				return;
			}
			diskLoaded = true;
			Path path = diskPath();
			if (!Files.isRegularFile(path)) {
				return;
			}
			try {
				JsonElement rootElement = JsonParser.parseString(Files.readString(path));
				if (rootElement == null || !rootElement.isJsonObject()) {
					return;
				}
				JsonObject players = rootElement.getAsJsonObject().getAsJsonObject("players");
				if (players == null) {
					return;
				}
				long now = System.currentTimeMillis();
				int loaded = 0;
				for (Map.Entry<String, JsonElement> item : players.entrySet()) {
					if (item.getValue() == null || !item.getValue().isJsonObject()) {
						continue;
					}
					JsonObject node = item.getValue().getAsJsonObject();
					long at = optLong(node, "at", 0L);
					if (!isShowableStale(at, now)) {
						continue;
					}
					if (!node.has("damage") || !node.has("rounds")) {
						continue;
					}
					JsonElement briefsElement = node.get("briefs");
					if (briefsElement == null || !briefsElement.isJsonArray()) {
						// Старый кеш без списка матчей не позволяет сверить локальные данные.
						continue;
					}
					List<MatchBrief> briefs = new ArrayList<>();
					for (JsonElement briefElement : briefsElement.getAsJsonArray()) {
						if (briefElement == null || !briefElement.isJsonObject()) {
							continue;
						}
						JsonObject briefNode = briefElement.getAsJsonObject();
						briefs.add(new MatchBrief(
								optString(briefNode, "arenaId", null),
								optString(briefNode, "map", null),
								optString(briefNode, "date", ""),
								(int) Math.max(0L, Math.min(Integer.MAX_VALUE,
										optLong(briefNode, "kills", 0L))),
								(int) Math.max(0L, Math.min(Integer.MAX_VALUE,
										optLong(briefNode, "deaths", 0L))),
								(int) Math.max(0L, Math.min(Integer.MAX_VALUE,
										optLong(briefNode, "assists", 0L))),
								Math.max(0L, optLong(briefNode, "damage", 0L)),
								Math.max(0L, optLong(briefNode, "rounds", 0L)),
								Math.max(0L, optLong(briefNode, "durationSeconds", 0L))));
					}
					Stats stats = new Stats(Math.max(0L, optLong(node, "kills", 0L)),
							Math.max(0L, optLong(node, "deaths", 0L)),
							Math.max(0L, optLong(node, "damage", 0L)),
							Math.max(0L, optLong(node, "rounds", 0L)),
							Math.max(0L, optLong(node, "playtimeSeconds", 0L)),
							Math.max(0L, optLong(node, "matches", 0L)), true, briefs);
					DISK.put(item.getKey().toLowerCase(Locale.ROOT), new DiskEntry(stats, at));
					loaded++;
				}
				if (loaded > 0) {
					CherryProfileClient.LOGGER.info(
							"Статистика PO взята из кеша {}: игроков {}", path, loaded);
				}
			} catch (Exception exception) {
				CherryProfileClient.LOGGER.warn("Файл статистики PO не прочитан {}", path, exception);
			}
		}
	}

	private static void storeDisk(String nickname, Stats stats, long at) {
		synchronized (DISK_LOCK) {
			DISK.put(nickname, new DiskEntry(stats, at));
			JsonObject players = new JsonObject();
			long now = System.currentTimeMillis();
			for (Map.Entry<String, DiskEntry> item : DISK.entrySet()) {
				DiskEntry entry = item.getValue();
				if (entry == null || !isFresh(entry.at(), now)) {
					continue;
				}
				JsonObject node = new JsonObject();
				node.addProperty("kills", entry.stats().kills());
				node.addProperty("deaths", entry.stats().deaths());
				node.addProperty("damage", entry.stats().damage());
				node.addProperty("rounds", entry.stats().rounds());
				node.addProperty("playtimeSeconds", entry.stats().playtimeSeconds());
				node.addProperty("matches", entry.stats().matches());
				JsonArray briefs = new JsonArray();
				for (MatchBrief brief : entry.stats().briefs()) {
					JsonObject briefNode = new JsonObject();
					if (brief.arenaId() != null) {
						briefNode.addProperty("arenaId", brief.arenaId());
					}
					if (brief.map() != null) {
						briefNode.addProperty("map", brief.map());
					}
					if (brief.date() != null) {
						briefNode.addProperty("date", brief.date());
					}
					briefNode.addProperty("kills", brief.kills());
					briefNode.addProperty("deaths", brief.deaths());
					briefNode.addProperty("assists", brief.assists());
					briefNode.addProperty("damage", brief.damage());
					briefNode.addProperty("rounds", brief.rounds());
					briefNode.addProperty("durationSeconds", brief.durationSeconds());
					briefs.add(briefNode);
				}
				node.add("briefs", briefs);
				node.addProperty("at", entry.at());
				players.add(item.getKey(), node);
			}
			JsonObject root = new JsonObject();
			root.add("players", players);
			Path path = diskPath();
			try {
				Files.createDirectories(path.getParent());
				Files.writeString(path, GSON.toJson(root));
			} catch (Exception exception) {
				CherryProfileClient.LOGGER.warn("Файл статистики PO не сохранён {}", path, exception);
			}
		}
	}

	private static String normalize(String rawNickname) {
		if (rawNickname == null) {
			return null;
		}
		String nickname = rawNickname.trim().toLowerCase(Locale.ROOT);
		return nickname.isEmpty() ? null : nickname;
	}

	private static JsonObject object(JsonObject object, String key) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return null;
		}
		JsonElement element = object.get(key);
		return element.isJsonObject() ? element.getAsJsonObject() : null;
	}

	private static JsonArray array(JsonObject object, String key) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return null;
		}
		JsonElement element = object.get(key);
		return element.isJsonArray() ? element.getAsJsonArray() : null;
	}

	private static String optString(JsonObject object, String key, String fallback) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		try {
			String value = object.get(key).getAsString();
			return value.isBlank() ? fallback : value;
		} catch (Exception e) {
			return fallback;
		}
	}

	private static boolean optBool(JsonObject object, String key, boolean fallback) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		try {
			return object.get(key).getAsBoolean();
		} catch (Exception e) {
			return fallback;
		}
	}

	private static long optLong(JsonObject object, String key, long fallback) {
		Long value = optLong(object, key);
		return value != null ? value : fallback;
	}

	private static Long optLong(JsonObject object, String key) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return null;
		}
		JsonElement element = object.get(key);
		if (!element.isJsonPrimitive()) {
			return null;
		}
		try {
			return element.getAsLong();
		} catch (Exception e) {
			try {
				double value = Double.parseDouble(element.getAsString().trim().replace(',', '.'));
				return Double.isNaN(value) || Double.isInfinite(value) ? null : Math.round(value);
			} catch (Exception ignored) {
				return null;
			}
		}
	}

	public enum Status {
		IDLE,
		LOADING,
		READY,
		ERROR
	}

	private record RankedEntry(String arenaId, boolean detailsAvailable, String map, String date,
			int kills, int deaths, int assists) {
	}

	private record DetailOutcome(RankedEntry entry, Detail detail) {
	}

	private record DiskEntry(Stats stats, long at) {
	}

	private record Detail(long durationSeconds, long damage, long rounds) {
	}

	public record MatchBrief(String arenaId, String map, String date, int kills, int deaths,
			int assists, long damage, long rounds, long durationSeconds) {
		public MatchBrief(String map, String date, int kills, int deaths, int assists,
				long damage, long rounds) {
			this(null, map, date, kills, deaths, assists, damage, rounds, 0L);
		}
	}

	public record Stats(long kills, long deaths, long damage, long rounds,
			long playtimeSeconds, long matches, boolean complete, List<MatchBrief> briefs) {
		public Stats(long kills, long deaths, long damage, long rounds,
				long playtimeSeconds, long matches, boolean complete) {
			this(kills, deaths, damage, rounds, playtimeSeconds, matches, complete, List.of());
		}

		public Stats {
			briefs = briefs == null ? List.of() : List.copyOf(briefs);
		}

		/** K/D как на сайте: при нуле смертей равен числу убийств. */
		public double kd() {
			return this.deaths > 0L ? this.kills / (double) this.deaths : this.kills;
		}

		/** ADR — средний урон за раунд. */
		public double adr() {
			return this.rounds > 0L ? this.damage / (double) this.rounds : 0.0;
		}
	}

	public record State(Status status, Stats stats, long updatedAt,
			int pages, int detailsDone, int detailsTotal) {
	}
}
