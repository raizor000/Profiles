package pizza.cherry.prof;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Настройки мода: цвет интерфейса, вид шкалы K/D, прозрачность, размер окна,
 * видимые блоки и источник рейтинга. Хранятся в config/cherryprof.json,
 * применяются сразу и переживают перезапуск.
 *
 * <p>Цвет задаётся оттенком (0–359): из него собираются и яркие надписи,
 * и тёмные панели окна. Насыщенность и яркость панелей постоянные,
 * поэтому любой оттенок остаётся читаемым на тёмном фоне.
 */
public final class ProfileConfig {
	public static final int DEFAULT_HUE = 42;
	private static final float SATURATION = 0.72F;
	private static final float BRIGHTNESS = 0.95F;

	public enum KdStyle {
		ARC,
		BAR
	}

	/** Что открывать при клике по нику игрока в чате: профиль сервера или окно мода. */
	public enum ChatProfile {
		SERVER,
		MOD
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static ProfileConfig instance;

	public static final float DEFAULT_OPACITY = 1.0F;
	public static final float DEFAULT_SCALE = 1.0F;

	private int hue = DEFAULT_HUE;
	private KdStyle kdStyle = KdStyle.BAR;
	private float opacity = DEFAULT_OPACITY;
	private float uiScale = DEFAULT_SCALE;
	private boolean showClan = true;
	private boolean showStats = true;
	// Boolean, а не boolean: в старых конфигах поля нет, и по умолчанию оно включено.
	private Boolean serverRating;
	// Boolean, а не boolean: звук включён по умолчанию, даже если поля в конфиге ещё нет.
	private Boolean sound;
	// Старые конфиги без поля открывают профиль мода — новое поведение по умолчанию.
	private ChatProfile chatProfile;

	private ProfileConfig() {
	}

	public static ProfileConfig get() {
		if (instance == null) {
			instance = read();
		}
		return instance;
	}

	private static ProfileConfig read() {
		ProfileConfig config = new ProfileConfig();
		Path path = path();
		if (!Files.exists(path)) {
			return config;
		}

		try {
			ProfileConfig saved = GSON.fromJson(Files.readString(path), ProfileConfig.class);
			if (saved != null) {
				config.hue = Math.floorMod(saved.hue, 360);
				config.kdStyle = saved.kdStyle == null ? KdStyle.BAR : saved.kdStyle;
				config.opacity = clamp(saved.opacity, 0.35F, 1.0F, DEFAULT_OPACITY);
				config.uiScale = clamp(saved.uiScale, 0.75F, 1.25F, DEFAULT_SCALE);
				config.showClan = saved.showClan;
				config.showStats = saved.showStats;
				config.serverRating = saved.serverRating == null ? Boolean.TRUE : saved.serverRating;
				config.sound = saved.sound == null ? Boolean.TRUE : saved.sound;
				config.chatProfile = saved.chatProfile == null ? ChatProfile.MOD : saved.chatProfile;
			}
		} catch (Exception e) {
			CherryProfileClient.LOGGER.warn("Настройки профиля не прочитаны, беру значения по умолчанию", e);
		}
		return config;
	}

	public void save() {
		try {
			Path path = path();
			Files.createDirectories(path.getParent());
			Files.writeString(path, GSON.toJson(this));
			CherryProfileClient.LOGGER.info("Настройки профиля сохранены: оттенок {} (цвет #{}, шкала K/D {}, чат {})",
					hue, String.format("%06X", accent() & 0xFFFFFF), kdStyle, chatProfile());
		} catch (IOException e) {
			CherryProfileClient.LOGGER.warn("Настройки профиля не сохранены", e);
		}
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("cherryprof.json");
	}

	/** Яркий цвет интерфейса, собранный из оттенка. */
	public int accent() {
		return hueColor(hue, SATURATION, BRIGHTNESS);
	}

	/** Тёмный оттенок того же цвета — для фона, рамок и плашек окна. */
	public int shade(float saturation, float brightness) {
		return hueColor(hue, saturation, brightness);
	}

	public int hue() {
		return hue;
	}

	public void hue(int value) {
		this.hue = Math.floorMod(value, 360);
	}

	public KdStyle kdStyle() {
		return kdStyle;
	}

	public void kdStyle(KdStyle style) {
		this.kdStyle = style;
	}

	private static float clamp(float value, float min, float max, float fallback) {
		if (value <= 0.0F) {
			return fallback;
		}
		return Math.max(min, Math.min(max, value));
	}

	/** Все настройки возвращаются к значениям по умолчанию. */
	public void reset() {
		this.hue = DEFAULT_HUE;
		this.kdStyle = KdStyle.BAR;
		this.opacity = DEFAULT_OPACITY;
		this.uiScale = DEFAULT_SCALE;
		this.showClan = true;
		this.showStats = true;
		this.serverRating = Boolean.TRUE;
		this.sound = Boolean.TRUE;
		this.chatProfile = ChatProfile.MOD;
	}

	/** Прозрачность окна: 0.35 — почти прозрачное, 1 — плотный фон. */
	public float opacity() {
		return opacity;
	}

	public void opacity(float value) {
		this.opacity = Math.max(0.35F, Math.min(1.0F, value));
	}

	/** Множитель размера окна. */
	public float uiScale() {
		return uiScale;
	}

	public void uiScale(float value) {
		this.uiScale = Math.max(0.75F, Math.min(1.25F, value));
	}

	public boolean showClan() {
		return showClan;
	}

	public void showClan(boolean value) {
		this.showClan = value;
	}

	public boolean showStats() {
		return showStats;
	}

	public void showStats(boolean value) {
		this.showStats = value;
	}

	/** Брать ли рейтинг с игрового сервера через /stats (иначе — MMR с сайта). */
	public boolean serverRating() {
		return this.serverRating == null || this.serverRating;
	}

	public void serverRating(boolean value) {
		this.serverRating = value;
	}

	/** Звук щелчка кнопок. */
	public boolean sound() {
		return this.sound == null || this.sound;
	}

	public void sound(boolean value) {
		this.sound = value;
	}

	/** Какой профиль открывать по клику на ник игрока в чате. */
	public ChatProfile chatProfile() {
		return this.chatProfile == null ? ChatProfile.MOD : this.chatProfile;
	}

	public void chatProfile(ChatProfile value) {
		this.chatProfile = value == null ? ChatProfile.MOD : value;
	}

	/** Яркий цвет для любого оттенка — нужен для градиента на ползунке. */
	public static int colorForHue(int hue) {
		return hueColor(hue, SATURATION, BRIGHTNESS);
	}

	/** Оттенок 0–359 в цвет ARGB с заданными насыщенностью и яркостью. */
	public static int hueColor(int hue, float saturation, float brightness) {
		float sector = Math.floorMod(hue, 360) / 60.0F;
		int index = (int) Math.floor(sector);
		float fraction = sector - index;

		float p = brightness * (1.0F - saturation);
		float q = brightness * (1.0F - saturation * fraction);
		float t = brightness * (1.0F - saturation * (1.0F - fraction));

		float red;
		float green;
		float blue;
		switch (index % 6) {
			case 0 -> {
				red = brightness;
				green = t;
				blue = p;
			}
			case 1 -> {
				red = q;
				green = brightness;
				blue = p;
			}
			case 2 -> {
				red = p;
				green = brightness;
				blue = t;
			}
			case 3 -> {
				red = p;
				green = q;
				blue = brightness;
			}
			case 4 -> {
				red = t;
				green = p;
				blue = brightness;
			}
			default -> {
				red = brightness;
				green = p;
				blue = q;
			}
		}

		return 0xFF000000
				| (Math.round(red * 255.0F) << 16)
				| (Math.round(green * 255.0F) << 8)
				| Math.round(blue * 255.0F);
	}
}
