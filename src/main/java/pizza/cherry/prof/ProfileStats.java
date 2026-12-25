package pizza.cherry.prof;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.dialog.DialogScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.dialog.body.DialogBody;
import net.minecraft.dialog.body.ItemDialogBody;
import net.minecraft.dialog.body.PlainMessageDialogBody;
import net.minecraft.dialog.type.Dialog;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/**
 * Рейтинг игрока с игрового сервера.
 *
 * <p>Мод не может получить серверный рейтинг через сайт cherry.pizza, поэтому при открытии
 * профиля он один раз отправляет обычную команду {@code /stats <ник>} и разбирает ответ
 * сервера — строки в чате или содержимое окна статистики. Значение запоминается в памяти
 * и показывается в карточке профиля; если сервер не ответил, остаётся рейтинг с сайта.</p>
 *
 * <p>Класс работает только на клиенте и ничего не отправляет на сервер, кроме самой команды
 * {@code /stats}, которую игрок и так может ввести вручную.</p>
 */
public final class ProfileStats {
	/** Как долго не повторять запрос для того же ника. */
	private static final long CACHE_MS = 60_000L;
	/** Сколько хранить ответ /stats на диске между запусками игры. */
	private static final long DISK_TTL_MS = 15L * 60L * 1000L;
	/** Общий таймаут ожидания ответа сервера. */
	private static final long RESPONSE_TIMEOUT_MS = 3_500L;
	/** Если сервер замолчал после хотя бы одной строки — считаем ответ законченным. */
	private static final long QUIET_MS = 700L;
	/** Сколько ждать серверное окно статистики, прежде чем взять рейтинг с сайта. */
	private static final long WINDOW_WAIT_MS = 2_000L;
	/** Сколько тишины в скрытом окне считать концом обновлений. */
	private static final long WINDOW_QUIET_MS = 300L;
	private static final int MAX_LINES = 24;

	private static final Pattern FORMATTING = Pattern.compile("\u00a7.");
	private static final Pattern RATING = Pattern.compile(
			"(?iuU)\\b(?:mmr|ммр|rating|рейтинг|elo|points|очки)\\b[^0-9+\\-]{0,24}([+\\-]?\\d[\\d\\s,._]*)");
	/** Строка вида «Серебро I - 796 PO» или «ТОП-1 - 2085 PO»: звание, затем очки. */
	private static final Pattern RANK_POINTS = Pattern.compile(
			"(?iuU)([\\p{L}][\\p{L}\\p{N} .\\-]{0,29}?)[ \\t]*(?:[-–—:][ \\t]*|\\r?\\n[ \\t]*)"
					+ "(\\d[\\d \\t,._]*)[ \\t]*(?:po\\b|p\\.o\\.|points?\\b|очк\\p{L}*)");
	/** Очки без звания: «796 PO». */
	private static final Pattern POINTS = Pattern.compile(
			"(?iuU)\\b(\\d[\\d \\t,._]*)[ \\t]*(?:po\\b|p\\.o\\.|points?\\b|очк\\p{L}*)");
	/** Рейтинг без числа, например «Рейтинг: PO» — тогда это звание. */
	private static final Pattern RATING_TEXT = Pattern.compile(
			"(?iuU)\\b(?:mmr|ммр|rating|рейтинг|elo)\\b[^\\p{L}\\p{N}]{0,4}([\\p{L}][\\p{L}\\p{N}_+\\-]{0,23})");
	/** Слова после «Рейтинг:», которые званием не являются. */
	private static final Set<String> RATING_NOISE = Set.of(
			"нет", "отсутствует", "недоступен", "неизвестно", "не", "без", "ранга", "звание",
			"звания", "место", "n/a", "na", "none", "unknown", "unranked", "игрок", "игрока",
			"игроки", "player", "players", "статистика", "сервер", "калибровка", "калибруется");
	private static final Pattern RANK = Pattern.compile(
			"(?iuU)\\b(?:rank|ранг|титул|звание|лига|место)\\b[^\\p{L}\\p{N}]{0,6}([\\p{L}\\p{N} _+\\-]{1,40})");
	/** Признаки диалога статистики: только такие диалоги перехватываем. */
	private static final Pattern STATS_WORDS = Pattern.compile(
			"(?iuU)\\b(?:стат\\p{L}*|stats?|рейтинг\\p{L}*|rating|ранг\\p{L}*|rank|mmr|ммр|po|очк\\p{L}*|место)\\b");

	private static final Map<String, Saved> SAVED = new ConcurrentHashMap<>();
	private static boolean diskLoaded;

	/** Последний ник, для которого сервер не знает команду /stats (чтобы не спамить в лог). */
	private static String noCommandNickname;
	/** Ники, для которых уже идёт запрос к cm2news ranked API. */
	private static final Set<String> CM2_RANKED_IN_FLIGHT = ConcurrentHashMap.newKeySet();

	/** Сколько времени закрывать серверное окно, которое /stats открывает вместо профиля. */
	private static long screenGuardUntil;
	private static Screen lastOurScreen;
	/** Серверное окно, содержимое которого читаем перед закрытием. */
	private static Screen guiScreen;
	private static int guiTicks;
	/** Сколько тиков ждать содержимое окна, если первый пакет пришёл пустым. */
	private static final int GUI_WAIT_TICKS = 3;
	/** Строки из этого окна уже прочитаны. */
	private static boolean guiRead;
	/** Сервер ответил окном, а не строками чата. */
	private static boolean guiResponse;

	/** До какого времени перехватываем окна и диалоги сервера после /stats. */
	private static long windowDeadline;
	/** Окно сервера, которое скрыли и содержимое которого читаем по пакетам. */
	private static int hiddenSyncId = -1;
	private static String hiddenTitle;
	private static long hiddenLastData;
	private static boolean hiddenRead;
	private static boolean hiddenTitleRecorded;

	/**
	 * Серверный ресурспак CounterMine рисует окно статистики кастомным шрифтом
	 * {@code glyphs:font}: каждый символ заголовка — это кодовая точка из font.json,
	 * за которой стоит обычная буква или цифра в атласе шрифта. Карта переводит такие
	 * кодовые точки в читаемый текст; для обычного текста она ничего не меняет.
	 */
	private static Object glyphSource;
	private static Map<Integer, String> glyphChars;
	private static boolean glyphWarned;

	private static String pendingNickname;
	private static long pendingStarted;
	private static long pendingDeadline;
	private static long pendingLastLine;
	private static final List<String> pendingLines = new ArrayList<>();

	private ProfileStats() {
	}

	/** Результат разбора ответа {@code /stats} для одного ника. */
	public static final class Saved {
		public Long rating;
		public String rank;
		public Long matches;
		public long updatedAt;
		public String error;
		public List<String> raw = new ArrayList<>();

		public boolean hasRating() {
			return this.rating != null;
		}

		public boolean hasRank() {
			return this.rank != null && !this.rank.isBlank();
		}
	}

	/** Приводит ник к виду, пригодному для команды и поиска в кэше. */
	public static String normalize(String nickname) {
		if (nickname == null) {
			return null;
		}
		String value = nickname.trim();
		while (value.startsWith("/")) {
			value = value.substring(1).trim();
		}
		if (value.isEmpty() || value.length() > 32) {
			return null;
		}
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (!Character.isLetterOrDigit(c) && c != '_' && c != '-' && c != '.') {
				return null;
			}
		}
		return value;
	}

	/**
	 * Вызывается из миксина при клике по элементу чата с командой.
	 * Если в настройках выбран профиль от мода и команда открывает профиль игрока,
	 * открывает окно мода и возвращает {@code true} — серверную команду тогда не отправляем.
	 */
	public static boolean openProfileFromChatClick(String command) {
		if (ProfileConfig.get().chatProfile() != ProfileConfig.ChatProfile.MOD) {
			return false;
		}
		String nickname = ChatProfileClick.nicknameFromCommand(command);
		if (nickname == null) {
			return false;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			return false;
		}
		CherryProfileClient.LOGGER.info("Чат: открываю профиль мода для {}", nickname);
		client.execute(() -> {
			CherryProfileClient.LOGGER.info("Чат: окно профиля {}", nickname);
			client.setScreen(new ProfileScreen(nickname));
		});
		return true;
	}

	/** Запрашивает рейтинг, если он ещё не запрашивался недавно. */
	public static void request(String nickname) {
		request(nickname, false);
	}

	/** Запрашивает рейтинг. {@code force} игнорирует недавний кэш (кнопка «Повторить»). */
	public static void request(String nickname, boolean force) {
		loadDisk();
		String nick = normalize(nickname);
		if (nick == null) {
			return;
		}

		// В настройках можно оставить только рейтинг с сайта — тогда команду не шлём.
		if (!ProfileConfig.get().serverRating()) {
			return;
		}

		String key = nick.toLowerCase(Locale.ROOT);
		long now = System.currentTimeMillis();
		Saved cached = SAVED.get(key);
		if (!force && cached != null && now - cached.updatedAt < CACHE_MS
				&& (cached.hasRating() || cached.hasRank())) {
			return;
		}

		// Основной источник — cm2news ranked API; если он не дал данных, фоллбэк на /stats.
		requestCm2Ranked(nick, force, true);
	}

	/** Фоллбэк: запрос рейтинга серверной командой /stats. */
	private static void requestServerStats(String nickname, boolean force) {
		String nick = normalize(nickname);
		if (nick == null) {
			return;
		}
		if (!ProfileConfig.get().serverRating()) {
			return;
		}

		MinecraftClient client = MinecraftClient.getInstance();
		var handler = client.getNetworkHandler();
		if (handler == null || client.player == null) {
			return;
		}

		var dispatcher = handler.getCommandDispatcher();
		if (dispatcher == null || dispatcher.getRoot().getChild("stats") == null) {
			if (!nick.equalsIgnoreCase(noCommandNickname)) {
				noCommandNickname = nick;
				CherryProfileClient.LOGGER.info(
						"Профиль {}: на сервере нет команды /stats, серверный фоллбэк недоступен", nick);
			}
			return;
		}
		noCommandNickname = null;

		String key = nick.toLowerCase(Locale.ROOT);
		long now = System.currentTimeMillis();
		Saved cached = SAVED.get(key);
		if (!force && cached != null && now - cached.updatedAt < CACHE_MS
				&& (cached.hasRating() || cached.hasRank())) {
			return;
		}

		if (pendingNickname != null && !pendingNickname.equals(key)) {
			finish(false);
		}
		if (pendingNickname != null && !force) {
			return;
		}

		pendingNickname = key;
		pendingStarted = now;
		pendingDeadline = now + RESPONSE_TIMEOUT_MS;
		pendingLastLine = 0L;
		guiResponse = false;
		guiScreen = null;
		guiTicks = 0;
		guiRead = false;
		closeHiddenWindow();
		hiddenSyncId = -1;
		hiddenTitle = null;
		hiddenLastData = 0L;
		hiddenRead = false;
		hiddenTitleRecorded = false;
		synchronized (pendingLines) {
			pendingLines.clear();
		}

		CherryProfileClient.LOGGER.info("Профиль {}: запрашиваю рейтинг командой /stats {}", nick, nick);
		Screen current = client.currentScreen;
		if (current instanceof ProfileScreen || current instanceof ProfileSettingsScreen
				|| current instanceof CompareScreen || current instanceof RatingStatsScreen
				|| current instanceof TopScreen) {
			lastOurScreen = current;
		}
		screenGuardUntil = now + WINDOW_WAIT_MS;
		windowDeadline = now + WINDOW_WAIT_MS;
		handler.sendChatCommand("stats " + nick);
	}

	/** Вызывается из события чата; собирает строки текущего ответа. */
	public static void onMessage(Text message) {
		if (pendingNickname == null || message == null) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now > pendingDeadline + 1_000L) {
			finish(false);
			return;
		}

		String line = FORMATTING.matcher(decodeGlyphText(message.getString())).replaceAll("")
				.replace('\u00a0', ' ')
				.trim();
		if (line.isEmpty() || line.length() > 512) {
			return;
		}

		synchronized (pendingLines) {
			if (pendingLines.size() < MAX_LINES) {
				pendingLines.add(line);
			}
		}
		pendingLastLine = now;
	}

	/** Вызывается каждый клиентский тик: закрывает запрос, когда сервер закончил отвечать. */
	public static void tick() {
		MinecraftClient client = MinecraftClient.getInstance();
		guardProfileScreen(client);
		tickHiddenWindow(client);

		if (pendingNickname == null) {
			return;
		}
		long now = System.currentTimeMillis();
		boolean disconnected = client.getNetworkHandler() == null || client.player == null;
		boolean timedOut = now >= pendingDeadline;
		boolean quiet = pendingLastLine > 0L && now - pendingLastLine >= QUIET_MS
				&& now - pendingStarted >= 1_500L;
		if (disconnected || timedOut || quiet) {
			finish(disconnected);
		}
	}

	/**
	 * Скрывает диалог сервера, пришедший вместо чата, и читает его текст.
	 * Вызывается из миксина до открытия окна, поэтому игрок диалог не видит.
	 *
	 * @return {@code true}, если пакет нужно отменить
	 */
	public static boolean hideServerDialog(Dialog dialog) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (dialog == null || !isWaitingForWindow(client)) {
			return false;
		}
		List<String> lines = new ArrayList<>();
		readDialog(dialog, lines);
		String text = String.join(" ", lines);
		// Чужой диалог (не про статистику) не трогаем.
		if (!STATS_WORDS.matcher(text).find()) {
			return false;
		}
		guiResponse = true;
		// Диалог «Статистика / Загружаем данные…» — только заглушка. Рейтинга в нём ещё нет,
		// поэтому не считаем его ответом и не запускаем таймер тишины: ждём окно с данными.
		Parsed parsed = parse(lines);
		if (parsed.rating() != null || parsed.rank() != null) {
			appendLines(lines);
			CherryProfileClient.LOGGER.info("Профиль {}: скрываю диалог сервера с рейтингом {}", pendingNickname, lines);
		} else {
			CherryProfileClient.LOGGER.info("Профиль {}: скрываю диалог-заглушку сервера {}, ждём окно",
					pendingNickname, lines);
		}
		return true;
	}

	/**
	 * Окно сервера уже открылось на один тик — сразу возвращаем профиль. Пакет не отменяем,
	 * чтобы клиент и сервер остались синхронны: содержимое прочитаем из пакетов и закроем окно.
	 */
	public static void hideServerWindow(int syncId, String title) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (!isWaitingForWindow(client)) {
			return;
		}
		hiddenSyncId = syncId;
		hiddenTitle = decodeGlyphText(title);
		hiddenRead = false;
		hiddenTitleRecorded = false;
		hiddenLastData = 0L;
		// Окно может открыться пустым и наполниться позже: ответ закончен только
		// после тишины в самом окне или по общему дедлайну.
		pendingLastLine = 0L;
		guiResponse = true;

		Screen current = client.currentScreen;
		if (!isOurScreen(current)) {
			Screen back = lastOurScreen;
			if (back != null) {
				client.setScreen(back);
			} else if (current != null) {
				client.setScreen(null);
			}
		}
		CherryProfileClient.LOGGER.info("Профиль {}: скрываю серверное окно «{}» (sync {})",
				pendingNickname, hiddenTitle, syncId);

		// В окне статистики данные могут быть не в предметах, а в самом заголовке,
		// нарисованном кастомным шрифтом сервера. Читаем заголовок сразу, а если в нём
		// уже есть рейтинг — закрываем окно пораньше, не дожидаясь пустых слотов.
		List<String> titleLines = new ArrayList<>();
		addLine(titleLines, hiddenTitle);
		if (!titleLines.isEmpty()) {
			appendLines(titleLines);
			hiddenTitleRecorded = true;
		}
		Parsed parsed = parse(titleLines);
		if (parsed.rating() != null || parsed.rank() != null) {
			hiddenRead = true;
			hiddenLastData = System.currentTimeMillis();
		}
	}

	/** Содержимое скрытого окна пришло целиком. */
	public static void onServerWindowItems(int syncId, List<ItemStack> contents) {
		if (hiddenSyncId < 0 || syncId != hiddenSyncId || pendingNickname == null || contents == null) {
			return;
		}
		List<String> lines = new ArrayList<>();
		if (!hiddenTitleRecorded) {
			addLine(lines, hiddenTitle);
		}
		// Последние 36 слотов — инвентарь игрока, его предметы к статистике не относятся.
		int containerSlots = Math.max(0, contents.size() - 36);
		boolean anyItem = false;
		for (int i = 0; i < containerSlots; i++) {
			ItemStack stack = contents.get(i);
			if (stack == null || stack.isEmpty()) {
				continue;
			}
			anyItem = true;
			addItem(lines, stack);
		}
		if (!anyItem) {
			// Окно открылось пустым: сервер пришлёт содержимое позже.
			CherryProfileClient.LOGGER.info("Профиль {}: серверное окно пустое, ждём предметы", pendingNickname);
			return;
		}
		if (!lines.isEmpty()) {
			appendLines(lines);
		}
		hiddenRead = true;
		hiddenTitleRecorded = true;
		hiddenLastData = System.currentTimeMillis();
	}

	/** Сервер обновил один слот скрытого окна. */
	public static void onServerWindowSlot(int syncId, int slot, ItemStack stack) {
		if (hiddenSyncId < 0 || syncId != hiddenSyncId || pendingNickname == null
				|| stack == null || stack.isEmpty()) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player == null || client.player.currentScreenHandler.syncId != syncId) {
			return;
		}
		var slots = client.player.currentScreenHandler.slots;
		int containerSlots = Math.max(0, slots.size() - 36);
		if (slot < 0 || slot >= containerSlots) {
			// Слот инвентаря игрока — это не статистика.
			return;
		}
		List<String> lines = new ArrayList<>();
		addItem(lines, stack);
		appendLines(lines);
		hiddenRead = true;
		hiddenLastData = System.currentTimeMillis();
	}

	/** Пока идёт ожидание ответа на /stats, окна и диалоги сервера перехватываются. */
	private static boolean isWaitingForWindow(MinecraftClient client) {
		if (pendingNickname == null || client.player == null || client.getNetworkHandler() == null) {
			return false;
		}
		return System.currentTimeMillis() <= windowDeadline;
	}

	private static void tickHiddenWindow(MinecraftClient client) {
		if (hiddenSyncId < 0) {
			return;
		}
		if (client.player == null || client.getNetworkHandler() == null
				|| client.player.currentScreenHandler.syncId != hiddenSyncId) {
			hiddenSyncId = -1;
			return;
		}
		long now = System.currentTimeMillis();
		boolean ended = pendingNickname == null;
		boolean timeout = now >= windowDeadline;
		boolean quiet = hiddenRead && now - hiddenLastData >= WINDOW_QUIET_MS;
		if (ended || timeout || quiet) {
			closeHiddenWindow();
			if (!ended && pendingNickname != null && (timeout || quiet)) {
				// Разбираем прочитанное сразу после закрытия окна, не дожидаясь общего таймаута.
				finish(false);
			}
		}
	}

	/** Закрывает скрытое окно так же, как это сделал бы игрок, и возвращает профиль. */
	private static void closeHiddenWindow() {
		int syncId = hiddenSyncId;
		hiddenSyncId = -1;
		hiddenLastData = 0L;
		hiddenRead = false;
		hiddenTitle = null;
		if (syncId < 0) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player == null || client.getNetworkHandler() == null) {
			return;
		}
		if (client.player.currentScreenHandler.syncId != syncId) {
			return;
		}
		CherryProfileClient.LOGGER.info("Профиль: закрываю скрытое серверное окно (sync {})", syncId);
		client.player.closeHandledScreen();
		Screen back = lastOurScreen;
		if (back != null && client.currentScreen == null) {
			client.setScreen(back);
		}
	}

	/**
	 * Сервер отвечает на /stats своим окном (сундук, книга и т. п.), и оно перекрывает
	 * профиль. Пока ждём ответ, любое чужое окно читаем и закрываем, сразу возвращая наше.
	 * Окно сервера успевает открыться только внутри тика, до отрисовки, поэтому игрок
	 * его не видит. Если предметы пришли не сразу, ждём до {@link #GUI_WAIT_TICKS} тиков.
	 */
	private static void guardProfileScreen(MinecraftClient client) {
		if (System.currentTimeMillis() > screenGuardUntil) {
			guiScreen = null;
			return;
		}
		// Смерть или выход с сервера важнее профиля: такие окна не перекрываем.
		if (client.getNetworkHandler() == null || client.player == null || !client.player.isAlive()) {
			lastOurScreen = null;
			guiScreen = null;
			return;
		}

		Screen current = client.currentScreen;
		if (current == null) {
			// Профиль закрыли сами — возвращать некуда.
			lastOurScreen = null;
			guiScreen = null;
			return;
		}
		if (isSystemScreen(current)) {
			// Экран смерти, выхода или загрузки не перекрываем.
			lastOurScreen = null;
			guiScreen = null;
			return;
		}
		if (isOurScreen(current)) {
			lastOurScreen = current;
			guiScreen = null;
			guiTicks = 0;
			guiRead = false;
			return;
		}
		if (lastOurScreen == null) {
			return;
		}

		if (current == guiScreen) {
			guiTicks++;
		} else {
			guiScreen = current;
			guiTicks = 0;
			guiRead = false;
		}
		if (!guiRead) {
			int added = readScreen(current);
			// -1 — окно не контейнер: читать нечего, закрываем сразу.
			// 0 — предметов пока нет: сервер может прислать их следующим пакетом.
			guiRead = added != 0;
		}
		if (!guiRead && guiTicks < GUI_WAIT_TICKS) {
			return;
		}

		guiScreen = null;
		guiTicks = 0;
		guiRead = false;
		CherryProfileClient.LOGGER.info("Профиль: закрываю серверное окно {} и возвращаю профиль",
				current.getClass().getSimpleName());
		client.setScreen(lastOurScreen);
	}

	private static boolean isOurScreen(Screen screen) {
		return screen instanceof ProfileScreen || screen instanceof ProfileSettingsScreen
				|| screen instanceof CompareScreen || screen instanceof RatingStatsScreen
				|| screen instanceof TopScreen;
	}

	/**
	 * Читает текст серверного окна: предметы контейнера или тело диалога.
	 *
	 * @return число добавленных строк; -1, если окно не поддерживается; 0, если пока пусто
	 */
	private static int readScreen(Screen screen) {
		if (pendingNickname == null) {
			return -1;
		}
		if (screen instanceof HandledScreen<?> handled) {
			return readContainerScreen(handled);
		}
		if (screen instanceof DialogScreen<?>) {
			return readDialogScreen(screen);
		}
		guiResponse = true;
		CherryProfileClient.LOGGER.info("Профиль {}: серверное окно {} — разбор не поддерживается",
				pendingNickname, screen.getClass().getSimpleName());
		return -1;
	}

	/** Читает название и описание предметов контейнера. */
	private static int readContainerScreen(HandledScreen<?> handled) {
		List<String> lines = new ArrayList<>();
		addLine(lines, handled.getTitle().getString());
		// Последние 36 слотов — инвентарь игрока, его предметы к статистике не относятся.
		var slots = handled.getScreenHandler().slots;
		int containerSlots = Math.max(0, slots.size() - 36);
		boolean anyItem = false;
		for (int i = 0; i < containerSlots; i++) {
			var stack = slots.get(i).getStack();
			if (stack.isEmpty()) {
				continue;
			}
			anyItem = true;
			addItem(lines, stack);
		}
		if (!anyItem) {
			// В контейнере пока пусто: возможно, содержимое придёт следующим пакетом.
			return 0;
		}
		return appendLines(lines);
	}

	/**
	 * Читает диалог, который сервер показывает вместо чата. Сам текст лежит в теле диалога,
	 * а объект диалога в окне приватный — достаём его по типу поля.
	 */
	private static int readDialogScreen(Screen screen) {
		Dialog dialog = findDialog(screen);
		if (dialog == null) {
			guiResponse = true;
			CherryProfileClient.LOGGER.info("Профиль {}: диалог {} не прочитан",
					pendingNickname, screen.getClass().getSimpleName());
			return -1;
		}

		List<String> lines = new ArrayList<>();
		readDialog(dialog, lines);
		if (lines.size() <= 1) {
			return 0;
		}
		return appendLines(lines);
	}

	/** Складывает заголовок и тело диалога в строки. */
	private static void readDialog(Dialog dialog, List<String> lines) {
		addLine(lines, dialog.common().title().getString());
		for (DialogBody body : dialog.common().body()) {
			if (body instanceof PlainMessageDialogBody plain) {
				addText(lines, plain.contents());
			} else if (body instanceof ItemDialogBody itemBody) {
				var stack = itemBody.item();
				if (!stack.isEmpty()) {
					addItem(lines, stack);
				}
				itemBody.description().ifPresent(description -> addText(lines, description.contents()));
			}
		}
	}

	/** Находит в окне поле с диалогом: имя поля в разных версиях разное, тип — один. */
	private static Dialog findDialog(Screen screen) {
		for (Class<?> type = screen.getClass(); type != null && type != Screen.class; type = type.getSuperclass()) {
			for (Field field : type.getDeclaredFields()) {
				if (!Dialog.class.isAssignableFrom(field.getType())) {
					continue;
				}
				try {
					field.setAccessible(true);
					return (Dialog) field.get(screen);
				} catch (ReflectiveOperationException | RuntimeException exception) {
					CherryProfileClient.LOGGER.warn("Профиль: диалог не прочитан — {}", exception.toString());
				}
			}
		}
		return null;
	}

	/** Добавляет название предмета и его описание. */
	private static void addItem(List<String> lines, ItemStack stack) {
		addLine(lines, stack.getName().getString());
		var lore = stack.getComponents().get(DataComponentTypes.LORE);
		if (lore != null) {
			for (var line : lore.lines()) {
				addLine(lines, line.getString());
			}
		}
	}

	/** Добавляет многострочный текст диалога по строкам. */
	private static void addText(List<String> lines, Text text) {
		if (text == null) {
			return;
		}
		for (String part : text.getString().split("\\R")) {
			addLine(lines, part);
		}
	}

	private static int appendLines(List<String> lines) {
		guiResponse = true;
		int added;
		synchronized (pendingLines) {
			int room = MAX_LINES - pendingLines.size();
			added = Math.min(room, lines.size());
			if (added > 0) {
				pendingLines.addAll(lines.subList(0, added));
			}
		}
		pendingLastLine = System.currentTimeMillis();
		CherryProfileClient.LOGGER.info("Профиль {}: прочитано серверное окно, строк {}: {}",
				pendingNickname, added, lines);
		return added;
	}

	/** Добавляет строку без цветовых кодов; пустые строки пропускает. */
	private static void addLine(List<String> lines, String text) {
		if (text == null) {
			return;
		}
		String clean = FORMATTING.matcher(decodeGlyphText(text)).replaceAll("")
				.replace('\u00a0', ' ').trim();
		if (!clean.isEmpty() && clean.length() <= 512) {
			lines.add(clean);
		}
	}

	/**
	 * Переводит текст, набранный кастомным серверным шрифтом {@code glyphs:font},
	 * в обычные буквы и цифры. Обычный текст возвращается как есть.
	 */
	private static String decodeGlyphText(String text) {
		String decoded = decodeGlyphTextPreserving(text);
		if (decoded == null) {
			return null;
		}
		return decoded.replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
	}

	/**
	 * Раскодирует серверный шрифт, сохраняя пробелы и переводы строк. Нужно для
	 * многострочных пакетов (шапка/подвал TAB и строки игроков), где важны границы строк.
	 */
	public static String decodeServerText(String text) {
		String decoded = decodeGlyphTextPreserving(text);
		return decoded == null ? null : decoded.replace('\u00a0', ' ');
	}

	private static String decodeGlyphTextPreserving(String text) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		Map<Integer, String> chars = glyphChars();
		if (chars.isEmpty()) {
			return text;
		}
		StringBuilder out = new StringBuilder(text.length());
		boolean changed = false;
		for (int i = 0; i < text.length();) {
			int codePoint = text.codePointAt(i);
			i += Character.charCount(codePoint);
			String replacement = chars.get(codePoint);
			if (replacement != null) {
				out.append(replacement);
				changed = true;
			} else {
				out.appendCodePoint(codePoint);
			}
		}
		if (!changed) {
			return text;
		}
		return out.toString();
	}

	/** Карта «кодовая точка шрифта → символ атласа» из ресурспака сервера. */
	private static Map<Integer, String> glyphChars() {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			return Map.of();
		}
		Object source = client.getResourceManager();
		Map<Integer, String> cached = glyphChars;
		if (source == glyphSource && cached != null) {
			return cached;
		}
		synchronized (ProfileStats.class) {
			if (source == glyphSource && glyphChars != null) {
				return glyphChars;
			}
			Map<Integer, String> loaded = new HashMap<>();
			try (InputStream stream = client.getResourceManager()
					.open(Identifier.of("glyphs", "font/font.json"));
					BufferedReader reader = new BufferedReader(
							new InputStreamReader(stream, StandardCharsets.UTF_8))) {
				JsonElement root = JsonParser.parseReader(reader);
				if (root != null && root.isJsonObject()) {
					JsonElement providersElement = root.getAsJsonObject().get("providers");
					if (providersElement != null && providersElement.isJsonArray()) {
						JsonArray providers = providersElement.getAsJsonArray();
						for (JsonElement providerElement : providers) {
							if (providerElement == null || !providerElement.isJsonObject()) {
								continue;
							}
							JsonObject provider = providerElement.getAsJsonObject();
							String type = jsonString(provider, "type");
							if ("space".equals(type)) {
								JsonElement advances = provider.get("advances");
								if (advances != null && advances.isJsonObject()) {
									for (String key : advances.getAsJsonObject().keySet()) {
										if (key != null && !key.isEmpty()) {
											loaded.put(key.codePointAt(0), " ");
										}
									}
								}
							} else if ("bitmap".equals(type)) {
								String file = jsonString(provider, "file");
								JsonElement charsElement = provider.get("chars");
								if (charsElement == null || !charsElement.isJsonArray()) {
									continue;
								}
								boolean atlas = file != null && file.endsWith("minecraft_font.png");
								int cell = 0;
								for (JsonElement rowElement : charsElement.getAsJsonArray()) {
									if (rowElement == null || !rowElement.isJsonPrimitive()) {
										continue;
									}
									String row = rowElement.getAsString();
									for (int i = 0; i < row.length();) {
										int codePoint = row.codePointAt(i);
										i += Character.charCount(codePoint);
										int currentCell = cell++;
										if (codePoint == ' ') {
											continue;
										}
										if (atlas) {
											String character = atlasCharacter(currentCell);
											if (character != null) {
												loaded.put(codePoint, character);
											}
										} else {
											// Картинка-иконка или фон окна, а не буква.
											loaded.put(codePoint, " ");
										}
									}
								}
							}
						}
					}
				}
			} catch (Exception exception) {
				if (!glyphWarned) {
					glyphWarned = true;
					CherryProfileClient.LOGGER.info(
							"Профиль: серверный шрифт glyphs:font не загружен ({})", exception.toString());
				}
			}
			glyphSource = source;
			glyphChars = loaded;
			return loaded;
		}
	}

	private static String jsonString(JsonObject object, String name) {
		JsonElement element = object.get(name);
		return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
	}

	/** Символ, нарисованный в ячейке атласа {@code minecraft_font.png} (сетка 16×16). */
	private static String atlasCharacter(int cell) {
		if (cell >= 0 && cell <= 94) {
			return String.valueOf((char) (32 + cell));
		}
		if (cell >= 96 && cell <= 115) {
			return String.valueOf("БГДЖЗИЛПУФЦЧШЩЪЫЬЭЮЯ".charAt(cell - 96));
		}
		if (cell >= 116 && cell <= 139) {
			return String.valueOf("бвгджзиклмнптфцчшщъыьэюя".charAt(cell - 116));
		}
		return switch (cell) {
			case 140 -> "Й";
			case 141 -> "й";
			case 142 -> "Ё";
			case 143 -> "ё";
			default -> null;
		};
	}

	/** Системные окна, которые нельзя закрывать вместо серверного /stats. */
	private static boolean isSystemScreen(Screen screen) {
		String name = screen.getClass().getSimpleName();
		return name.equals("DeathScreen") || name.equals("DisconnectedScreen")
				|| name.equals("TitleScreen") || name.equals("ProgressScreen")
				|| name.equals("DownloadingTerrainScreen");
	}

	/** Наше окно закрыли сами — больше не возвращаем его вместо серверных окон. */
	public static void releaseScreen(Screen screen) {
		if (lastOurScreen == screen) {
			lastOurScreen = null;
		}
	}

	/** Запоминает наше окно, чтобы вернуть его после серверного окна /stats. */
	public static void rememberScreen(Screen screen) {
		if (screen instanceof ProfileScreen || screen instanceof ProfileSettingsScreen
				|| screen instanceof CompareScreen || screen instanceof RatingStatsScreen
				|| screen instanceof TopScreen) {
			lastOurScreen = screen;
		}
	}

	/** Рейтинг для отображения: серверный, а если его нет — значение с сайта. */
	public static String displayRating(String nickname, long siteMmr) {
		if (!ProfileConfig.get().serverRating()) {
			return formatNumber(siteMmr);
		}
		Saved saved = get(nickname);
		if (saved != null && saved.hasRating()) {
			return formatNumber(saved.rating);
		}
		if (saved != null && saved.hasRank()) {
			return saved.rank;
		}
		return formatNumber(siteMmr);
	}

	/** Рейтинг взят с сервера (/stats), а не с сайта: только тогда открывается окно PO. */
	public static boolean ratingFromServer(String nickname) {
		if (!ProfileConfig.get().serverRating()) {
			return false;
		}
		Saved saved = get(nickname);
		return saved != null && saved.hasRating();
	}

	/** Число матчей из ответа сервера или null, если его нет. */
	public static Long matches(String nickname) {
		if (!ProfileConfig.get().serverRating()) {
			return null;
		}
		Saved saved = get(nickname);
		return saved == null ? null : saved.matches;
	}

	/** Очки PO из ответа сервера или null, если их нет. */
	public static Long points(String nickname) {
		if (!ProfileConfig.get().serverRating()) {
			return null;
		}
		Saved saved = get(nickname);
		return saved == null ? null : saved.rating;
	}

	/** Звание игрока из ответа сервера или null, если его нет. */
	public static String rank(String nickname) {
		if (!ProfileConfig.get().serverRating()) {
			return null;
		}
		Saved saved = get(nickname);
		return saved != null && saved.hasRank() ? saved.rank : null;
	}

	/** Игрок на калибровке (ranked доступен, но профиль не зарегистрирован). */
	public static boolean isCalibration(String nickname) {
		String rank = rank(nickname);
		return rank != null && rank.toLowerCase(Locale.ROOT).startsWith("калибров");
	}

	/** Подсказка для блока рейтинга: показывает источник и, если есть, ранг. */
	public static String tooltip(String nickname) {
		if (!ProfileConfig.get().serverRating()) {
			return Lang.get("cherryprof.tip.mmr");
		}
		Saved saved = get(nickname);
		if (saved != null && (saved.hasRating() || saved.hasRank())) {
			if (saved.hasRank()) {
				return Lang.get("cherryprof.tip.rating.rank", saved.rank);
			}
			return Lang.get("cherryprof.tip.rating.server");
		}
		return Lang.get("cherryprof.tip.rating");
	}

	public static Saved get(String nickname) {
		loadDisk();
		String nick = normalize(nickname);
		return nick == null ? null : SAVED.get(nick.toLowerCase(Locale.ROOT));
	}

	/** Файл с последними ответами /stats: переживают перезапуск игры. */
	private static Path diskPath() {
		return ProfileStore.resolve("stats.json");
	}

	private static void loadDisk() {
		if (diskLoaded) {
			return;
		}
		diskLoaded = true;
		Path path = diskPath();
		if (!Files.exists(path)) {
			return;
		}
		try {
			JsonElement rootElement = JsonParser.parseString(Files.readString(path));
			if (rootElement == null || !rootElement.isJsonObject()) {
				return;
			}
			JsonObject root = rootElement.getAsJsonObject();
			long now = System.currentTimeMillis();
			int loaded = 0;
			for (String key : root.keySet()) {
				JsonElement nodeElement = root.get(key);
				if (nodeElement == null || !nodeElement.isJsonObject()) {
					continue;
				}
				JsonObject node = nodeElement.getAsJsonObject();
				long at = node.has("updatedAt") && !node.get("updatedAt").isJsonNull()
						? node.get("updatedAt").getAsLong() : 0L;
				if (at <= 0L || now - at > DISK_TTL_MS) {
					continue;
				}
				Saved saved = new Saved();
				if (node.has("rating") && !node.get("rating").isJsonNull()) {
					saved.rating = node.get("rating").getAsLong();
				}
				if (node.has("rank") && !node.get("rank").isJsonNull()) {
					saved.rank = node.get("rank").getAsString();
				}
				if (node.has("matches") && !node.get("matches").isJsonNull()) {
					saved.matches = node.get("matches").getAsLong();
				}
				saved.updatedAt = at;
				SAVED.putIfAbsent(key, saved);
				loaded++;
			}
			if (loaded > 0) {
				CherryProfileClient.LOGGER.info("Статистика с сервера взята с диска: профилей {}", loaded);
			}
		} catch (Exception exception) {
			CherryProfileClient.LOGGER.warn("Файл статистики с сервера не прочитан", exception);
		}
	}

	private static void saveDisk() {
		JsonObject root = new JsonObject();
		long now = System.currentTimeMillis();
		for (Map.Entry<String, Saved> entry : SAVED.entrySet()) {
			Saved saved = entry.getValue();
			if (saved.updatedAt <= 0L || now - saved.updatedAt > DISK_TTL_MS) {
				continue;
			}
			JsonObject node = new JsonObject();
			if (saved.rating != null) {
				node.addProperty("rating", saved.rating);
			}
			if (saved.rank != null) {
				node.addProperty("rank", saved.rank);
			}
			if (saved.matches != null) {
				node.addProperty("matches", saved.matches);
			}
			node.addProperty("updatedAt", saved.updatedAt);
			root.add(entry.getKey(), node);
		}
		try {
			Path path = diskPath();
			Files.createDirectories(path.getParent());
			Files.writeString(path, root.toString());
		} catch (Exception exception) {
			CherryProfileClient.LOGGER.warn("Файл статистики с сервера не сохранён", exception);
		}
	}

	private static String optString(JsonObject object, String key) {
		JsonElement element = object == null ? null : object.get(key);
		if (element == null || element.isJsonNull()) {
			return null;
		}
		try {
			String value = element.getAsString();
			return value == null || value.isBlank() ? null : value;
		} catch (Exception ignored) {
			return null;
		}
	}

	private static boolean optBoolean(JsonObject object, String key, boolean fallback) {
		JsonElement element = object == null ? null : object.get(key);
		if (element == null || element.isJsonNull()) {
			return fallback;
		}
		try {
			return element.getAsBoolean();
		} catch (Exception ignored) {
			return fallback;
		}
	}

	private static Long optLong(JsonObject object, String key) {
		JsonElement element = object == null ? null : object.get(key);
		if (element == null || element.isJsonNull()) {
			return null;
		}
		try {
			return element.getAsLong();
		} catch (Exception ignored) {
			try {
				return Long.parseLong(element.getAsString().trim());
			} catch (Exception ignored2) {
				return null;
			}
		}
	}

	/**
	 * Основной источник рейтинга: cm2news ranked API.
	 * Если данных нет и включён фоллбэк, пробуем серверную команду /stats.
	 */
	private static void requestCm2Ranked(String nickname, boolean force, boolean fallbackToServerStats) {
		String nick = normalize(nickname);
		if (nick == null) {
			return;
		}
		String key = nick.toLowerCase(Locale.ROOT);
		long now = System.currentTimeMillis();
		Saved cached = SAVED.get(key);
		if (!force && cached != null && now - cached.updatedAt < CACHE_MS
				&& (cached.hasRating() || cached.hasRank())) {
			return;
		}
		if (!CM2_RANKED_IN_FLIGHT.add(key)) {
			return;
		}

		Cm2Api.submit(() -> {
			boolean gotData = false;
			try {
				String baseUrl = Cm2Api.API_URL + java.net.URLEncoder.encode(nick, StandardCharsets.UTF_8);
				String url = baseUrl + "/ranked";
				CherryProfileClient.LOGGER.info("Профиль {}: запрашиваю cm2news ranked API: {}", nick, url);
				JsonObject root = null;
				try {
					root = Cm2Api.getJson(url);
				} catch (Exception e) {
					CherryProfileClient.LOGGER.warn("Профиль {}: /ranked не доступен ({}), пробую базовый профиль", nick, e.toString());
					// /ranked может быть закрыт (403) — берём ranked_v2 из базового профиля.
					try {
						root = Cm2Api.getJson(baseUrl);
					} catch (Exception e2) {
						CherryProfileClient.LOGGER.warn("Профиль {}: базовый cm2news профиль тоже не сработал: {}", nick, e2.toString());
					}
				}
				if (root == null) {
					CherryProfileClient.LOGGER.info("Профиль {}: cm2news ranked API вернул 404/пустой ответ", nick);
				} else {
					String status = optString(root, "status");
					CherryProfileClient.LOGGER.info("Профиль {}: cm2news ranked API ответ: status={}, keys={}", nick, status, root.keySet());
					if ("ok".equals(status)) {
						JsonObject data = root.has("data") && root.get("data").isJsonObject()
								? root.getAsJsonObject("data") : null;
						CherryProfileClient.LOGGER.info("Профиль {}: cm2news ranked data keys={}", nick,
								data == null ? "null" : data.keySet());
						JsonObject ranked = data != null && data.has("ranked_v2") && data.get("ranked_v2").isJsonObject()
								? data.getAsJsonObject("ranked_v2") : null;
						// /ranked может возвращать сам ranked_v2 как data.
						if (ranked == null && data != null && data.has("profile") && data.has("available")) {
							ranked = data;
						}
						CherryProfileClient.LOGGER.info("Профиль {}: cm2news ranked_v2={}", nick,
								ranked == null ? "null" : ranked.keySet());
						if (ranked != null) {
							CherryProfileClient.LOGGER.info("Профиль {}: cm2news ranked_v2 available={}, profile={}",
									nick, optBoolean(ranked, "available", false),
									ranked.has("profile") ? String.valueOf(ranked.get("profile")) : "missing");
						}
						if (ranked != null && optBoolean(ranked, "available", false)) {
							JsonObject profile = ranked.has("profile") && ranked.get("profile").isJsonObject()
									? ranked.getAsJsonObject("profile") : null;
							boolean registered = optBoolean(ranked, "registered", false);
							if (profile != null) {
								Long rating = optLong(profile, "rating");
								Long playMatch = optLong(profile, "play_match");
								CherryProfileClient.LOGGER.info("Профиль {}: cm2news profile rating={}, play_match={}",
										nick, rating, playMatch);
								if (rating != null || playMatch != null) {
									Saved saved = SAVED.computeIfAbsent(key, ignored -> new Saved());
									if (rating != null) {
										saved.rating = rating;
									}
									if (playMatch != null) {
										saved.matches = playMatch;
									}
									saved.error = null;
									saved.updatedAt = System.currentTimeMillis();
									saveDisk();
									gotData = true;
									CherryProfileClient.LOGGER.info("Профиль {}: рейтинг взят из cm2news ranked API (рейтинг {}, матчей {})",
											nick, saved.rating, saved.matches);
								}
							} else if (!registered) {
								// Ранкед доступен, но аккаунт не зарегистрирован/на калибровке —
								// /stats опрашивать не нужно.
								Saved saved = SAVED.computeIfAbsent(key, ignored -> new Saved());
								saved.rating = null;
								saved.rank = "Калибровка 0/5";
								saved.error = null;
								saved.updatedAt = System.currentTimeMillis();
								saveDisk();
								gotData = true;
								CherryProfileClient.LOGGER.info("Профиль {}: cm2news ranked_v2 registered=false, показываю калибровку", nick);
							}
						}
					}
				}
			} catch (Exception e) {
				CherryProfileClient.LOGGER.warn("Профиль {}: ranked API cm2news не сработал: {}", nick, e.toString());
			} finally {
				CM2_RANKED_IN_FLIGHT.remove(key);
			}

			if (!gotData && fallbackToServerStats) {
				CherryProfileClient.LOGGER.info("Профиль {}: cm2news ranked API не дал данных, пробую /stats", nick);
				MinecraftClient client = MinecraftClient.getInstance();
				if (client != null) {
					client.execute(() -> requestServerStats(nick, force));
				}
			}
		});
	}

	public static boolean isPending(String nickname) {
		String nick = normalize(nickname);
		return nick != null && pendingNickname != null && pendingNickname.equals(nick.toLowerCase(Locale.ROOT));
	}

	public static boolean hasPending() {
		return pendingNickname != null;
	}

	/** Формат больших чисел: 12 345. */
	public static String formatNumber(long value) {
		return String.format(Locale.ROOT, "%,d", value).replace(',', ' ');
	}

	private static void finish(boolean disconnected) {
		String key = pendingNickname;
		if (key == null) {
			return;
		}
		closeHiddenWindow();

		List<String> lines;
		synchronized (pendingLines) {
			lines = new ArrayList<>(pendingLines);
			pendingLines.clear();
		}
		pendingNickname = null;
		pendingLastLine = 0L;

		Saved saved = SAVED.computeIfAbsent(key, ignored -> new Saved());
		saved.raw = lines;
		boolean fromGui = guiResponse;
		guiResponse = false;
		if (lines.isEmpty()) {
			saved.error = disconnected ? "notConnected" : (fromGui ? "guiEmpty" : "noResponse");
			CherryProfileClient.LOGGER.warn("Профиль {}: сервер не ответил на /stats ({})", key, saved.error);
			return;
		}

		Parsed parsed = parse(lines);
		if (parsed.rating != null) {
			saved.rating = parsed.rating;
		}
		if (parsed.rank != null) {
			saved.rank = parsed.rank;
		}
		if (parsed.matches != null) {
			saved.matches = parsed.matches;
		}
		if (parsed.rating == null && parsed.rank == null && parsed.matches == null) {
			saved.error = "unparsed";
			CherryProfileClient.LOGGER.warn("Профиль {}: не удалось найти рейтинг в ответе /stats: {}", key, lines);
		} else {
			saved.error = null;
			saved.updatedAt = System.currentTimeMillis();
			saveDisk();
			CherryProfileClient.LOGGER.info("Профиль {}: /stats — рейтинг {}, ранг '{}', матчей {}",
					key, saved.rating, saved.rank, saved.matches);
		}
	}

	private record Parsed(Long rating, String rank, Long matches) {
	}

	private static Parsed parse(List<String> lines) {
		String text = String.join("\n", lines);
		Long rating = null;
		String rank = null;

		Matcher ratingMatcher = RATING.matcher(text);
		if (ratingMatcher.find()) {
			rating = parseNumber(ratingMatcher.group(1));
		}
		Matcher rankPoints = RANK_POINTS.matcher(text);
		if (rankPoints.find()) {
			if (rating == null) {
				rating = parseNumber(rankPoints.group(2));
			}
			if (rank == null) {
				rank = cleanRank(rankPoints.group(1));
			}
		}
		if (rating == null) {
			Matcher points = POINTS.matcher(text);
			if (points.find()) {
				rating = parseNumber(points.group(1));
			}
		}
		Matcher rankMatcher = RANK.matcher(text);
		if (rank == null && rankMatcher.find()) {
			rank = cleanRank(rankMatcher.group(1));
		}
		// «Рейтинг: PO» — рейтинг записан званием, а не числом.
		if (rating == null && rank == null) {
			Matcher textRating = RATING_TEXT.matcher(text);
			while (textRating.find()) {
				String value = cleanRank(textRating.group(1));
				if (isRatingWord(value)) {
					rank = value;
					break;
				}
			}
		}
		return new Parsed(rating, rank, parseMatches(text));
	}

	/**
	 * Число матчей из строки вида «Maтчи 3 0 1 3 521 ycтaнoвoк» или «Матчи 3013».
	 * Сервер рисует цифры этого числа по одной через пробел, поэтому однозначные
	 * цифры подряд склеиваются в одно число, а следующее за ними многозначное число —
	 * уже другая статистика.
	 */
	private static Long parseMatches(String text) {
		String normalized = normalizeRankHomoglyphs(text);
		String lower = normalized.toLowerCase(Locale.ROOT);
		int index = lower.indexOf("матчи");
		String marker = "матчи";
		if (index < 0) {
			index = lower.indexOf("matches");
			marker = "matches";
		}
		if (index < 0) {
			return null;
		}
		String[] tokens = normalized.substring(index + marker.length()).trim().split("\\s+");
		if (tokens.length == 0) {
			return null;
		}
		List<String> singles = new ArrayList<>();
		int i = 0;
		while (i < tokens.length && tokens[i].matches("[0-9]")) {
			singles.add(tokens[i]);
			i++;
		}
		if (singles.size() >= 2) {
			return parseNumber(String.join("", singles));
		}
		if (singles.size() == 1) {
			// «1 591» — обычная запись тысячи с пробелом.
			if (i < tokens.length && tokens[i].matches("[0-9]{3}")) {
				return parseNumber(tokens[i - 1] + tokens[i]);
			}
			return parseNumber(singles.get(0));
		}
		return tokens[0].matches("[0-9]+") ? parseNumber(tokens[0]) : null;
	}

	/** Слово после «Рейтинг:» — это звание, а не служебное слово вроде «нет». */
	private static boolean isRatingWord(String value) {
		if (value == null || value.isBlank() || value.length() > 24 || value.matches("[0-9]+")) {
			return false;
		}
		String lower = value.toLowerCase(Locale.ROOT);
		return !RATING_NOISE.contains(lower);
	}

	private static Long parseNumber(String value) {
		if (value == null) {
			return null;
		}
		boolean negative = value.trim().startsWith("-");
		String digits = value.replaceAll("[^0-9]", "");
		if (digits.isEmpty() || digits.length() > 18) {
			return null;
		}
		try {
			long number = Long.parseLong(digits);
			return negative ? -number : number;
		} catch (NumberFormatException exception) {
			return null;
		}
	}

	private static String cleanRank(String value) {
		String rank = value.trim();
		rank = rank.replaceAll("(?iu)\\s+(?:mmr|ммр|rating|рейтинг|elo|points|очк\\p{L}*)\\b.*$", "");
		rank = rank.replaceAll("(?iu)^(?:player|игрок|игрока|of|is)\\s+", "");
		rank = rank.replaceAll("[\\s:;,.|\\-–—]+$", "");
		if (rank.length() > 40) {
			rank = rank.substring(0, 40).trim();
		}
		// «Место: 5» — это позиция, а не звание.
		if (rank.isBlank() || rank.matches("[0-9 \\s]+")) {
			return null;
		}
		return normalizeRankHomoglyphs(rank);
	}

	/**
	 * В кастомном шрифте CounterMine русские буквы, совпадающие по начертанию
	 * с латинскими, закодированы латинскими символами. Возвращаем званию обычную кириллицу.
	 */
	private static String normalizeRankHomoglyphs(String rank) {
		boolean cyrillic = false;
		for (int i = 0; i < rank.length(); i++) {
			char c = rank.charAt(i);
			if (c >= '\u0400' && c <= '\u04ff') {
				cyrillic = true;
				break;
			}
		}
		if (!cyrillic) {
			return rank;
		}
		StringBuilder out = new StringBuilder(rank.length());
		for (int i = 0; i < rank.length(); i++) {
			char c = rank.charAt(i);
			out.append(switch (c) {
				case 'A' -> 'А';
				case 'B' -> 'В';
				case 'C' -> 'С';
				case 'E' -> 'Е';
				case 'H' -> 'Н';
				case 'K' -> 'К';
				case 'M' -> 'М';
				case 'O' -> 'О';
				case 'P' -> 'Р';
				case 'T' -> 'Т';
				case 'X' -> 'Х';
				case 'a' -> 'а';
				case 'c' -> 'с';
				case 'e' -> 'е';
				case 'o' -> 'о';
				case 'p' -> 'р';
				case 'x' -> 'х';
				case 'y' -> 'у';
				default -> c;
			});
		}
		return out.toString();
	}
}
