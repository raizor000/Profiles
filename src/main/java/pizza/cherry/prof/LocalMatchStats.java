package pizza.cherry.prof;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Локальные результаты ranked-матчей, снятые с самого клиента в момент окончания матча:
 * строка игрока из списка TAB (убийства, смерти, помощь, HS%, урон) и шапка/подвал TAB
 * (карта, режим, счёт). Хранятся в {@code %LOCALAPPDATA%\Profiles\local_matches.json}.
 *
 * <p>Эти данные дополняют статистику cm2news: для матчей, которые есть и там, и в локальном
 * файле, убийства/смерти/урон/раунды берутся из игры, а время в ranked и число матчей —
 * с сайта; для матчей, появившихся после последнего сканирования сайта, добавляются
 * локальные значения. Матчи 0:0 не сохраняются и не учитываются.</p>
 */
public final class LocalMatchStats {
	private static final String FILE_NAME = "local_matches.json";
	private static final int MAX_RECORDS_PER_PLAYER = 1000;
	private static final long DUPLICATE_WINDOW_MS = 120_000L;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Object LOCK = new Object();
	private static final Map<String, List<MatchRecord>> MATCHES = new HashMap<>();
	private static final Map<String, CachedCombined> COMBINED = new HashMap<>();
	private static final Pattern FORMATTING = Pattern.compile("\u00a7.");
	private static final Pattern NUMBER_TOKEN = Pattern.compile("\\d[\\d,]*%?");
	private static final Pattern SCORE_PAIR = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*[:xX/\\-–—]\\s*(\\d{1,2})(?!\\d)");
	private static final Pattern SCORE_CT = Pattern.compile(
			"(?iuU)(?<![\\p{L}\\p{N}])CT(?![\\p{L}\\p{N}])[^0-9\\n]{0,16}(\\d{1,2})(?!\\d)");
	private static final Pattern SCORE_T = Pattern.compile(
			"(?iuU)(?<![\\p{L}\\p{N}])T(?![\\p{L}\\p{N}])[^0-9\\n]{0,16}(\\d{1,2})(?!\\d)");
	private static final Pattern LINE_PAIR = Pattern.compile("^\\s*(\\d{1,2})[\\s/|]+(\\d{1,2})\\s*$");
	private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
	private static final String[] MAP_NAMES = {
			"Dust2", "Mirage", "Cache", "Anubis", "Ancient", "Nuke", "Inferno", "Vertigo",
			"Overpass", "Train", "Agency", "Office", "Italy", "Tuscan", "Cobblestone",
			"Zoo", "Biome", "Pool", "Lake", "Shelter", "Grotto", "Rails", "Resort", "Monkey",
			"Ruins", "Sandstone", "Museum", "Villa", "Chinatown", "Subzero", "Breach", "Studio",
			"Rialto", "Basalt", "Edin", "Favela", "Abbey", "Thrift", "Signal", "Grail", "Ravine",
			"Mills", "Baggage", "Shorttrain", "Bank", "Contra", "Safehouse", "Transit", "Marquis",
			"Warden", "Thera", "Frostbite", "Savanna", "Kalahari", "Mutiny", "Bazaar", "Selva",
			"Brewery", "Junction", "Toledo", "Dust"
	};
	private static boolean loaded;
	private static long localRevision;
	private static Pending pending;
	private static String lastLoggedHeader = "";
	private static String lastLoggedFooter = "";

	private LocalMatchStats() {
	}

	/** Наблюдает шапку/подвал списка TAB (сырой текст пакета сервера). */
	public static void observeTab(String rawHeader, String rawFooter) {
		String header = cleanText(rawHeader);
		String footer = cleanText(rawFooter);
		if (header.isEmpty() && footer.isEmpty()) {
			return;
		}
		String combined = (header + "\n" + footer).trim();
		boolean rankedNow = looksRanked(combined);
		String map = parseMap(header);
		if (map == null) {
			map = parseMap(combined);
		}
		int[] score = parseScore(footer, header);
		synchronized (LOCK) {
			loadLocked();
			if (pending == null) {
				pending = new Pending();
			}
			if (!header.isEmpty()) {
				pending.header = header;
			}
			if (!footer.isEmpty()) {
				pending.footer = footer;
			}
			if (rankedNow) {
				pending.ranked = true;
				pending.mode = "ranked";
			} else if (!pending.ranked) {
				pending.mode = "lobby";
			}
			if (map != null) {
				pending.map = map;
			}
			if (score != null) {
				pending.score1 = score[0];
				pending.score2 = score[1];
				pending.rounds = score[0] + score[1];
			}
			if (!Objects.equals(lastLoggedHeader, header) || !Objects.equals(lastLoggedFooter, footer)) {
				lastLoggedHeader = header;
				lastLoggedFooter = footer;
				CherryProfileClient.LOGGER.info("Матч: шапка/подвал TAB [{}] / [{}]",
						logText(header), logText(footer));
			}
		}
	}

	/**
	 * Наблюдает раскодированную строку локального игрока из списка TAB.
	 * В строке CounterMine после денег ({@code $...}) идут пять чисел:
	 * убийства, смерти, помощь, HS%, урон.
	 */
	public static void observeRow(String rawNickname, String rawRow) {
		String nickname = normalize(rawNickname);
		if (nickname == null || rawRow == null) {
			return;
		}
		String cleanRow = cleanText(rawRow).replaceAll("\\s+", " ").trim();
		RowStats row = parseRow(cleanRow);
		if (row == null) {
			return;
		}
		synchronized (LOCK) {
			loadLocked();
			if (pending == null) {
				pending = new Pending();
			}
			boolean changed = !row.equals(pending.row) || !nickname.equals(pending.nickname)
					|| !cleanRow.equals(pending.rawRow);
			pending.nickname = nickname;
			pending.row = row;
			pending.rawRow = cleanRow;
			pending.rowSeen = true;
			pending.rowUpdatedAt = System.currentTimeMillis();
			if (pending.startedAt == 0L) {
				pending.startedAt = pending.rowUpdatedAt;
			}
			if (changed) {
				CherryProfileClient.LOGGER.info("Матч {}: строка TAB [{}]", rawNickname, logText(cleanRow));
			}
		}
	}

	/** Сервер разорвал соединение или перенёс игрока (в т.ч. после матча) — сохраняем снимок. */
	public static void onServerDisconnect() {
		synchronized (LOCK) {
			loadLocked();
			Pending finished = pending;
			pending = null;
			if (finished != null) {
				saveLocked(finished, "отключение сервером");
			}
		}
	}

	/** Сбрасывает незавершённое наблюдение без сохранения (новый вход в мир). */
	public static void resetPending() {
		synchronized (LOCK) {
			pending = null;
			lastLoggedHeader = "";
			lastLoggedFooter = "";
		}
	}

	/** Сохранённые матчи игрока, новые сверху. */
	public static List<MatchRecord> records(String rawNickname) {
		String nickname = normalize(rawNickname);
		if (nickname == null) {
			return List.of();
		}
		synchronized (LOCK) {
			loadLocked();
			List<MatchRecord> list = MATCHES.get(nickname);
			if (list == null || list.isEmpty()) {
				return List.of();
			}
			List<MatchRecord> copy = new ArrayList<>(list);
			copy.sort(Comparator.comparingLong(MatchRecord::savedAt).reversed());
			return List.copyOf(copy);
		}
	}

	/**
	 * Итоговая статистика PO: cm2news (время, матчи, старая история) + локальные
	 * матчи из игры (убийства, смерти, урон, ADR, HS%). Если {@code cm2} ещё не готов,
	 * возвращаются только локальные данные.
	 */
	public static Combined combined(String rawNickname, Cm2RankedStats.Stats cm2, long cm2ScannedAt) {
		String nickname = normalize(rawNickname);
		synchronized (LOCK) {
			loadLocked();
			List<MatchRecord> local = List.of();
			if (nickname != null) {
				List<MatchRecord> stored = MATCHES.get(nickname);
				if (stored != null && !stored.isEmpty()) {
					local = List.copyOf(stored);
				}
				CachedCombined cached = COMBINED.get(nickname);
				if (cached != null && cached.cm2() == cm2 && cached.cm2ScannedAt() == cm2ScannedAt
						&& cached.revision() == localRevision) {
					return cached.result();
				}
			}
			Combined result = computeCombined(local, cm2, cm2ScannedAt);
			if (nickname != null) {
				COMBINED.put(nickname, new CachedCombined(cm2, cm2ScannedAt, localRevision, result));
			}
			return result;
		}
	}

	private static Combined computeCombined(List<MatchRecord> local, Cm2RankedStats.Stats cm2,
			long cm2ScannedAt) {
		if (cm2 == null) {
			return combineLocalOnly(local);
		}
		long kills = Math.max(0L, cm2.kills());
		long deaths = Math.max(0L, cm2.deaths());
		long damage = Math.max(0L, cm2.damage());
		long rounds = Math.max(0L, cm2.rounds());
		long playtime = Math.max(0L, cm2.playtimeSeconds());
		long matches = Math.max(0L, cm2.matches());
		List<Cm2RankedStats.MatchBrief> briefs = cm2.briefs() == null
				? List.of() : cm2.briefs();
		boolean briefsAvailable = !briefs.isEmpty();
		boolean[] used = new boolean[briefs.size()];
		List<LocalMatch> included = new ArrayList<>();
		for (MatchRecord record : local) {
			if (isZeroDraw(record)) {
				continue;
			}
			int matchedIndex = findBrief(record, briefs, used);
			if (matchedIndex >= 0) {
				used[matchedIndex] = true;
				Cm2RankedStats.MatchBrief brief = briefs.get(matchedIndex);
				long briefRounds = Math.max(0L, brief.rounds());
				long localRounds = record.rounds() > 0L ? record.rounds() : briefRounds;
				long briefDamage = Math.max(0L, brief.damage());
				long localDamage = localRounds > 0L ? Math.max(0L, record.damage()) : briefDamage;
				kills += (long) record.kills() - brief.kills();
				deaths += (long) record.deaths() - brief.deaths();
				damage += localDamage - briefDamage;
				rounds += localRounds - briefRounds;
				included.add(new LocalMatch(record.kills(), record.headshotPercent()));
			} else if (isNewUnmatched(record, cm2, cm2ScannedAt, briefsAvailable)) {
				kills += record.kills();
				deaths += record.deaths();
				// Без известного числа раундов урон нового матча не добавляем,
				// иначе ADR временно завысится до ближайшего полного сканирования cm2news.
				if (record.rounds() > 0L) {
					damage += Math.max(0L, record.damage());
					rounds += record.rounds();
				}
				matches++;
				included.add(new LocalMatch(record.kills(), record.headshotPercent()));
			}
		}
		kills = Math.max(0L, kills);
		deaths = Math.max(0L, deaths);
		damage = Math.max(0L, damage);
		rounds = Math.max(0L, rounds);
		matches = Math.max(0L, matches);
		Headshot headshot = headshot(included);
		return new Combined(kills, deaths, damage, rounds, playtime, matches,
				true, headshot.has(), headshot.percent(), !local.isEmpty(), cm2.complete());
	}

	private static Combined combineLocalOnly(List<MatchRecord> local) {
		long kills = 0L;
		long deaths = 0L;
		long damage = 0L;
		long rounds = 0L;
		long matches = 0L;
		List<LocalMatch> included = new ArrayList<>();
		for (MatchRecord record : local) {
			if (isZeroDraw(record)) {
				continue;
			}
			kills += record.kills();
			deaths += record.deaths();
			damage += Math.max(0L, record.damage());
			rounds += Math.max(0L, record.rounds());
			matches++;
			included.add(new LocalMatch(record.kills(), record.headshotPercent()));
		}
		Headshot headshot = headshot(included);
		return new Combined(kills, deaths, damage, rounds, 0L, matches,
				false, headshot.has(), headshot.percent(), matches > 0L, true);
	}

	private static boolean isNewUnmatched(MatchRecord record, Cm2RankedStats.Stats cm2,
			long cm2ScannedAt, boolean briefsAvailable) {
		if (cm2ScannedAt <= 0L) {
			return false;
		}
		if (record.savedAt() > cm2ScannedAt) {
			return true;
		}
		// Полное сканирование: локального матча нет среди карточек cm2news — значит,
		// сайт его ещё не учёл (или это 0:0, которые не считаем и не сохраняем).
		return cm2.complete() && (briefsAvailable || cm2.matches() == 0L);
	}

	private static int findBrief(MatchRecord record, List<Cm2RankedStats.MatchBrief> briefs,
			boolean[] used) {
		String recordDate = recordDate(record);
		int best = -1;
		int bestScore = -1;
		for (int i = 0; i < briefs.size(); i++) {
			if (used[i]) {
				continue;
			}
			Cm2RankedStats.MatchBrief brief = briefs.get(i);
			if (brief.kills() != record.kills() || brief.deaths() != record.deaths()
					|| brief.assists() != record.assists()) {
				continue;
			}
			int score = 0;
			if (sameMap(record.map(), brief.map())) {
				score += 4;
			}
			if (recordDate != null && brief.date() != null
					&& recordDate.equals(brief.date().trim())) {
				score += 2;
			}
			if (score > bestScore) {
				bestScore = score;
				best = i;
			}
		}
		return best;
	}

	private static boolean sameMap(String first, String second) {
		if (first == null || second == null || first.isBlank() || second.isBlank()) {
			return false;
		}
		String left = first.trim();
		String right = second.trim();
		if (left.equalsIgnoreCase(right)) {
			return true;
		}
		return ("Dust2".equalsIgnoreCase(left) && ("Dust II".equalsIgnoreCase(right)
				|| "Dust 2".equalsIgnoreCase(right)))
				|| ("Dust2".equalsIgnoreCase(right) && ("Dust II".equalsIgnoreCase(left)
				|| "Dust 2".equalsIgnoreCase(left)));
	}

	private static String recordDate(MatchRecord record) {
		try {
			if (record.savedAt() <= 0L) {
				return null;
			}
			return DATE_FORMAT.format(Instant.ofEpochMilli(record.savedAt())
					.atZone(ZoneId.systemDefault()));
		} catch (Exception exception) {
			return null;
		}
	}

	private static Headshot headshot(List<LocalMatch> records) {
		long kills = 0L;
		double headshotKills = 0.0;
		for (LocalMatch match : records) {
			kills += match.kills();
			headshotKills += match.kills() * (match.headshotPercent() / 100.0);
		}
		if (kills <= 0L) {
			return new Headshot(false, 0);
		}
		int percent = (int) Math.round(headshotKills * 100.0 / kills);
		return new Headshot(true, Math.max(0, Math.min(100, percent)));
	}

	private static boolean isZeroDraw(MatchRecord record) {
		return record.scoreTeam1() != null && record.scoreTeam2() != null
				&& record.scoreTeam1() == 0 && record.scoreTeam2() == 0;
	}

	private static void saveLocked(Pending p, String reason) {
		if (p == null || !p.rowSeen || !p.ranked || p.nickname == null || p.row == null) {
			return;
		}
		if (p.score1 != null && p.score2 != null && p.score1 == 0 && p.score2 == 0) {
			CherryProfileClient.LOGGER.info("Матч {}: счёт 0:0 — не учитываю и не сохраняю ({})",
					p.nickname, reason);
			return;
		}
		RowStats row = p.row;
		if (row.kills == 0 && row.deaths == 0 && row.damage == 0) {
			CherryProfileClient.LOGGER.info("Матч {}: нулевая статистика — не сохраняю ({})",
					p.nickname, reason);
			return;
		}
		long rounds = p.score1 != null && p.score2 != null
				? (long) p.score1 + p.score2 : Math.max(0L, p.rounds);
		long adr = rounds > 0L ? Math.round(row.damage / (double) rounds) : 0L;
		long savedAt = System.currentTimeMillis();
		List<MatchRecord> list = MATCHES.computeIfAbsent(p.nickname, key -> new ArrayList<>());
		for (MatchRecord previous : list) {
			if (savedAt - previous.savedAt() <= DUPLICATE_WINDOW_MS
					&& previous.kills() == row.kills && previous.deaths() == row.deaths
					&& previous.assists() == row.assists && previous.damage() == row.damage) {
				CherryProfileClient.LOGGER.info("Матч {}: такой результат уже сохранён, пропускаю", p.nickname);
				return;
			}
		}
		MatchRecord record = new MatchRecord(p.nickname, savedAt, p.map,
				p.mode != null ? p.mode : "ranked",
				row.kills, row.deaths, row.assists, row.headshotPercent, row.damage,
				rounds, adr, p.score1, p.score2);
		list.add(record);
		if (list.size() > MAX_RECORDS_PER_PLAYER) {
			list.subList(0, list.size() - MAX_RECORDS_PER_PLAYER).clear();
		}
		localRevision++;
		COMBINED.remove(p.nickname);
		writeDiskLocked();
		CherryProfileClient.LOGGER.info(
				"Матч {}: сохранён локально ({}): карта {}, K/D/A {}/{}/{}, HS {}%, урон {}, раундов {}, ADR {}, счёт {}:{}",
				p.nickname, reason, p.map != null ? p.map : "—",
				row.kills, row.deaths, row.assists, row.headshotPercent, row.damage, rounds, adr,
				p.score1 != null ? p.score1 : "?", p.score2 != null ? p.score2 : "?");
	}

	private static RowStats parseRow(String row) {
		if (row == null || row.isEmpty()) {
			return null;
		}
		List<Integer> all = numericTokens(row);
		List<Integer> afterMoney = null;
		int money = row.lastIndexOf('$');
		if (money >= 0) {
			afterMoney = numericTokens(row.substring(money + 1));
		}
		List<Integer> numbers;
		if (afterMoney != null && afterMoney.size() >= 5) {
			numbers = afterMoney;
		} else if (all.size() >= 5) {
			numbers = all;
		} else {
			return null;
		}
		if (numbers.size() > 5) {
			numbers = numbers.subList(numbers.size() - 5, numbers.size());
		}
		int kills = numbers.get(0);
		int deaths = numbers.get(1);
		int assists = numbers.get(2);
		int hs = numbers.get(3);
		int damage = numbers.get(4);
		if (hs < 0 || hs > 100 || kills > 100_000 || deaths > 100_000 || assists > 100_000
				|| damage > 10_000_000) {
			return null;
		}
		return new RowStats(kills, deaths, assists, hs, damage);
	}

	private static List<Integer> numericTokens(String text) {
		List<Integer> numbers = new ArrayList<>();
		if (text == null || text.isBlank()) {
			return numbers;
		}
		for (String token : text.trim().split("\\s+")) {
			Integer value = numberToken(token);
			if (value != null) {
				numbers.add(value);
			}
		}
		return numbers;
	}

	private static Integer numberToken(String token) {
		if (token == null) {
			return null;
		}
		String value = token.trim();
		if (value.isEmpty() || value.startsWith("$")) {
			return null;
		}
		if (value.endsWith("%")) {
			value = value.substring(0, value.length() - 1);
		}
		if (!NUMBER_TOKEN.matcher(value).matches()) {
			return null;
		}
		try {
			String digits = value.replace(",", "");
			if (digits.isEmpty() || digits.length() > 9) {
				return null;
			}
			return Integer.parseInt(digits);
		} catch (NumberFormatException exception) {
			return null;
		}
	}

	private static String parseMap(String text) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		String flat = text.replace('\n', ' ');
		if (containsWord(flat, "Dust II") || containsWord(flat, "Dust 2")) {
			return "Dust2";
		}
		for (String map : MAP_NAMES) {
			if (containsWord(flat, map)) {
				return map;
			}
		}
		return null;
	}

	private static boolean containsWord(String text, String word) {
		Pattern pattern = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(word)
				+ "(?![\\p{L}\\p{N}])");
		return pattern.matcher(text).find();
	}

	private static int[] parseScore(String footer, String header) {
		int[] score = parseScoreText(footer);
		if (score != null) {
			return score;
		}
		return parseScoreText(header);
	}

	private static int[] parseScoreText(String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		int[] labeled = parseLabeledScore(text);
		if (labeled != null) {
			return labeled;
		}
		Matcher pair = SCORE_PAIR.matcher(text);
		while (pair.find()) {
			int first = Integer.parseInt(pair.group(1));
			int second = Integer.parseInt(pair.group(2));
			if (first <= 30 && second <= 30) {
				return new int[]{first, second};
			}
		}
		for (String line : text.split("\\R")) {
			Matcher linePair = LINE_PAIR.matcher(line);
			if (linePair.matches()) {
				int first = Integer.parseInt(linePair.group(1));
				int second = Integer.parseInt(linePair.group(2));
				if (first <= 30 && second <= 30) {
					return new int[]{first, second};
				}
			}
		}
		return null;
	}

	private static int[] parseLabeledScore(String text) {
		Matcher ct = SCORE_CT.matcher(text);
		Matcher t = SCORE_T.matcher(text);
		if (ct.find() && t.find()) {
			int first = Integer.parseInt(ct.group(1));
			int second = Integer.parseInt(t.group(1));
			if (first <= 30 && second <= 30) {
				return new int[]{first, second};
			}
		}
		return null;
	}

	private static boolean looksRanked(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		String lower = text.toLowerCase(Locale.ROOT);
		return lower.contains("ranked") || lower.contains("рейтинг") || lower.contains("competitive");
	}

	private static String cleanText(String raw) {
		if (raw == null || raw.isEmpty()) {
			return "";
		}
		String decoded = ProfileStats.decodeServerText(raw);
		if (decoded == null || decoded.isEmpty()) {
			return "";
		}
		decoded = FORMATTING.matcher(decoded).replaceAll("").replace('\u00a0', ' ');
		String[] lines = decoded.split("\\R", -1);
		StringBuilder out = new StringBuilder(decoded.length());
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].replace('\t', ' ').replaceAll(" {2,}", " ").trim();
			if (i > 0) {
				out.append('\n');
			}
			out.append(line);
		}
		return out.toString().trim();
	}

	private static String logText(String text) {
		if (text == null) {
			return "";
		}
		String flat = text.replace('\n', '|');
		return flat.length() <= 400 ? flat : flat.substring(0, 400) + "…";
	}

	private static Path diskPath() {
		return ProfileStore.resolve(FILE_NAME);
	}

	private static void loadLocked() {
		if (loaded) {
			return;
		}
		loaded = true;
		Path path = diskPath();
		if (!Files.isRegularFile(path)) {
			return;
		}
		try {
			JsonElement rootElement = JsonParser.parseString(Files.readString(path));
			if (rootElement == null || !rootElement.isJsonObject()) {
				return;
			}
			JsonElement matchesElement = rootElement.getAsJsonObject().get("matches");
			if (matchesElement == null || !matchesElement.isJsonObject()) {
				return;
			}
			JsonObject players = matchesElement.getAsJsonObject();
			int count = 0;
			for (Map.Entry<String, JsonElement> item : players.entrySet()) {
				String nickname = normalize(item.getKey());
				if (nickname == null || item.getValue() == null || !item.getValue().isJsonArray()) {
					continue;
				}
				List<MatchRecord> list = new ArrayList<>();
				for (JsonElement element : item.getValue().getAsJsonArray()) {
					if (element == null || !element.isJsonObject()) {
						continue;
					}
					JsonObject node = element.getAsJsonObject();
					MatchRecord record = new MatchRecord(
							nickname,
							Math.max(0L, optLong(node, "savedAt", 0L)),
							optString(node, "map", null),
							optString(node, "mode", "ranked"),
							(int) Math.max(0L, optLong(node, "kills", 0L)),
							(int) Math.max(0L, optLong(node, "deaths", 0L)),
							(int) Math.max(0L, optLong(node, "assists", 0L)),
							(int) Math.max(0L, Math.min(100L, optLong(node, "headshotPercent", 0L))),
							Math.max(0L, optLong(node, "damage", 0L)),
							Math.max(0L, optLong(node, "rounds", 0L)),
							Math.max(0L, optLong(node, "adr", 0L)),
							optInteger(node, "scoreTeam1"),
							optInteger(node, "scoreTeam2"));
					if (isZeroDraw(record)) {
						continue;
					}
					list.add(record);
					count++;
				}
				if (!list.isEmpty()) {
					list.sort(Comparator.comparingLong(MatchRecord::savedAt));
					if (list.size() > MAX_RECORDS_PER_PLAYER) {
						list = new ArrayList<>(list.subList(list.size() - MAX_RECORDS_PER_PLAYER, list.size()));
					}
					MATCHES.put(nickname, list);
				}
			}
			if (count > 0) {
				localRevision++;
				COMBINED.clear();
				CherryProfileClient.LOGGER.info("Локальная статистика матчей прочитана из {}: записей {}",
						path, count);
			}
		} catch (Exception exception) {
			CherryProfileClient.LOGGER.warn("Файл локальной статистики матчей не прочитан {}: {}",
					path, exception.toString());
		}
	}

	private static void writeDiskLocked() {
		JsonObject matches = new JsonObject();
		for (Map.Entry<String, List<MatchRecord>> item : MATCHES.entrySet()) {
			JsonArray array = new JsonArray();
			for (MatchRecord record : item.getValue()) {
				if (isZeroDraw(record)) {
					continue;
				}
				JsonObject node = new JsonObject();
				node.addProperty("savedAt", record.savedAt());
				if (record.map() != null) {
					node.addProperty("map", record.map());
				}
				if (record.mode() != null) {
					node.addProperty("mode", record.mode());
				}
				node.addProperty("kills", record.kills());
				node.addProperty("deaths", record.deaths());
				node.addProperty("assists", record.assists());
				node.addProperty("headshotPercent", record.headshotPercent());
				node.addProperty("damage", record.damage());
				node.addProperty("rounds", record.rounds());
				node.addProperty("adr", record.adr());
				if (record.scoreTeam1() != null) {
					node.addProperty("scoreTeam1", record.scoreTeam1());
				}
				if (record.scoreTeam2() != null) {
					node.addProperty("scoreTeam2", record.scoreTeam2());
				}
				array.add(node);
			}
			matches.add(item.getKey(), array);
		}
		JsonObject root = new JsonObject();
		root.addProperty("version", 1);
		root.add("matches", matches);
		Path path = diskPath();
		try {
			Files.writeString(path, GSON.toJson(root));
		} catch (Exception exception) {
			CherryProfileClient.LOGGER.warn("Файл локальной статистики матчей не сохранён {}: {}",
					path, exception.toString());
		}
	}

	private static String normalize(String rawNickname) {
		if (rawNickname == null) {
			return null;
		}
		String nickname = rawNickname.trim().toLowerCase(Locale.ROOT);
		return nickname.isEmpty() ? null : nickname;
	}

	private static String optString(JsonObject object, String key, String fallback) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		try {
			String value = object.get(key).getAsString();
			return value.isBlank() ? fallback : value;
		} catch (Exception exception) {
			return fallback;
		}
	}

	private static long optLong(JsonObject object, String key, long fallback) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return fallback;
		}
		try {
			return object.get(key).getAsLong();
		} catch (Exception exception) {
			return fallback;
		}
	}

	private static Integer optInteger(JsonObject object, String key) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return null;
		}
		try {
			return object.get(key).getAsInt();
		} catch (Exception exception) {
			return null;
		}
	}

	private static final class Pending {
		String nickname;
		String header = "";
		String footer = "";
		String map;
		String mode;
		String rawRow = "";
		RowStats row;
		boolean rowSeen;
		boolean ranked;
		int rounds;
		Integer score1;
		Integer score2;
		long startedAt;
		long rowUpdatedAt;
	}

	private record RowStats(int kills, int deaths, int assists, int headshotPercent, int damage) {
	}

	private record LocalMatch(int kills, int headshotPercent) {
	}

	private record Headshot(boolean has, int percent) {
	}

	private record CachedCombined(Cm2RankedStats.Stats cm2, long cm2ScannedAt,
			long revision, Combined result) {
	}

	public record MatchRecord(
			String nickname,
			long savedAt,
			String map,
			String mode,
			int kills,
			int deaths,
			int assists,
			int headshotPercent,
			long damage,
			long rounds,
			long adr,
			Integer scoreTeam1,
			Integer scoreTeam2) {
	}

	public record Combined(
			long kills,
			long deaths,
			long damage,
			long rounds,
			long playtimeSeconds,
			long matches,
			boolean hasPlaytime,
			boolean hasHeadshot,
			int headshotPercent,
			boolean hasLocal,
			boolean complete) {
		/** K/D как на сайте: при нуле смертей равен числу убийств. */
		public double kd() {
			return this.deaths > 0L ? this.kills / (double) this.deaths : this.kills;
		}

		/** ADR — средний урон за раунд. */
		public double adr() {
			return this.rounds > 0L ? this.damage / (double) this.rounds : 0.0;
		}

		public boolean hasData() {
			return this.hasPlaytime || this.hasLocal || this.matches > 0L || this.kills > 0L
					|| this.deaths > 0L || this.damage > 0L;
		}
	}
}
