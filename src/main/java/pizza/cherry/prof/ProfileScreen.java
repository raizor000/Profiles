package pizza.cherry.prof;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/**
 * Окно профиля в виде карточки игрока: фото и плашка статуса слева, шкала
 * «убийства/смерти» с K/D по центру, ниже — статистика в рамках.
 */
public class ProfileScreen extends Screen {
	private static final int PANEL_WIDTH = 520;
	private static final int PANEL_HEIGHT = 230;
	private static final int LEFT_WIDTH = 140;
	private static final int PADDING = 16;

	// Левая колонка: фото, плашка статуса, имена и клан со страной.
	private static final int AVATAR_SIZE = 110;
	private static final int AVATAR_X = 15;
	private static final int AVATAR_Y = 12;
	private static final int REG_DATE_Y = 146;
	private static final int PRIME_Y = 137;
	private static final int TOP_NAME_Y = 157;
	private static final int BOTTOM_NAME_Y = 176;
	private static final int EXTRA_LEFT_Y = 188;

	// Правая колонка: шкала K/D и сетка статистики в рамках.
	private static final int CONTENT_LEFT = LEFT_WIDTH + 12;
	private static final int CONTENT_RIGHT = PANEL_WIDTH - PADDING;
	private static final int CONTENT_MIDDLE = (CONTENT_LEFT + CONTENT_RIGHT) / 2;
	private static final int STAT_ROW_1_Y = 112;
	private static final int STAT_ROW_2_Y = 142;
	private static final int STAT_ROW_3_Y = 172;
	private static final int STAT_BOX_WIDTH = 113;
	private static final int STAT_BOX_HEIGHT = 28;
	private static final int RANK_ICON_SIZE = 13;
	private static final int RANK_ICON_TEXTURE_SIZE = 16;
	private static final int STAT_COLUMN_2_X = CONTENT_LEFT + 119;
	private static final int STAT_COLUMN_3_X = CONTENT_LEFT + 238;

	// Дуга K/D — второй вид шкалы из настроек.
	private static final int ARC_CENTER_Y = 78;
	private static final int ARC_RADIUS = 40;
	private static final int ARC_THICKNESS = 7;
	private static final int ARC_TEX_MARGIN = 1;
	private static final int ARC_TEX_WIDTH = ARC_RADIUS * 2 + ARC_TEX_MARGIN * 2;
	private static final int ARC_TEX_HEIGHT = ARC_RADIUS + ARC_TEX_MARGIN * 2;
	private static final ArcRasterizer ARC_RASTERIZER = new ArcRasterizer(ARC_RADIUS, ARC_THICKNESS, ARC_TEX_MARGIN);

	// Кнопка настроек — полупрозрачная, в правом верхнем углу карточки.
	private static final int GEAR_SIZE = 16;
	private static final int GEAR_OFFSET_X = PANEL_WIDTH - 24;
	private static final int GEAR_OFFSET_Y = 6;
	private static final int GEAR_ICON_SIZE = 12;
	private static final int GEAR_TEXTURE_SIZE = 64;
	/** Белая шестерёнка: белый цвет заменится цветом интерфейса. */
	private static final Identifier GEAR_TEXTURE = Identifier.of(CherryProfileClient.MOD_ID, "textures/gui/gear.png");

	// Кнопка «Сравнить» внизу левой колонки.
	private static final int COMPARE_WIDTH = 104;
	private static final int COMPARE_HEIGHT = 16;
	private static final int COMPARE_X = (LEFT_WIDTH - COMPARE_WIDTH) / 2;
	private static final int COMPARE_Y = 198;
	private static final long COPIED_HINT_MS = 1800L;

	// Кнопка «Копировать строку профиля» рядом с шестерёнкой.
	private static final int COPY_SIZE = 16;
	private static final int COPY_OFFSET_X = PANEL_WIDTH - 44;
	private static final int COPY_OFFSET_Y = 6;

	// Кнопка повтора в окне ошибки.
	private static final int RETRY_WIDTH = 92;
	private static final int RETRY_HEIGHT = 20;

	// Фон, рамки и плашки окна красятся выбранным оттенком —
	// это тёмные варианты того же цвета, поэтому текст остаётся читаемым.
	private static final int TEXT_COLOR = 0xFFFFFFFF;
	private static final int LABEL_COLOR = 0xFF8C99A5;
	private static final int GOOD_COLOR = 0xFF3FCB7E;
	private static final int WARN_COLOR = 0xFFFF6B6B;
	private static final int HINT_COLOR = 0xFF55606B;

	// Анимация: окно проявляется и чуть выезжает, строки появляются по очереди,
	// цифры плавно досчитываются от нуля, шкала заполняется.
	private static final long WINDOW_FADE_MS = 380L;
	private static final long CONTENT_FADE_MS = 320L;
	private static final long COUNT_MS = 850L;
	private static final long STAGGER_MS = 70L;

	private static final AtomicInteger TEXTURE_COUNTER = new AtomicInteger();

	private final String requestedName;
	private long openTimeMs = System.currentTimeMillis();
	private long readyTimeMs = -1L;
	private float windowAlpha = 1.0F;

	private float panelX;
	private float panelY;
	private float panelScale = 1.0F;

	private State state = State.LOADING;
	private boolean startedLoading;
	private boolean avatarRequested;
	private boolean extraLoaded;

	private ProfileData data;
	private PlayerExtra extra;
	private String errorMessage = "";

	private Identifier arcId;
	private NativeImageBackedTexture arcTexture;
	private final int[] arcPixels = new int[ARC_TEX_WIDTH * ARC_TEX_HEIGHT];
	private float arcLastCount = -1.0F;
	private float arcLastBoundary = -1.0F;
	private float arcLastAlpha = -1.0F;
	private int arcLastTrack;
	private int arcLastGood;
	private int arcLastWarn;

	private Identifier avatarId;
	private int avatarWidth;
	private int avatarHeight;

	private Identifier backgroundId;
	private int backgroundWidth;
	private int backgroundHeight;
	private boolean backgroundRequested;

	private Identifier frameId;
	private int frameWidth;
	private int frameHeight;
	private boolean frameRequested;

	private Identifier flagId;
	private int flagWidth;
	private int flagHeight;
	private boolean flagRequested;
	private String flagCode;

	private long copiedUntil;
	private String copiedNick = "";

	private enum State {
		LOADING,
		READY,
		ERROR
	}

	public ProfileScreen(String nickname) {
		super(Text.literal(Lang.get("cherryprof.profile.title", nickname)));
		this.requestedName = nickname;
	}

	@Override
	protected void init() {
		CherryProfileClient.LOGGER.info("Профиль {}: окно создано ({}x{})", this.requestedName, this.width, this.height);
		if (!this.startedLoading) {
			this.startedLoading = true;
			startLoading(false);
		}
	}

	/** Окно показано заново (в том числе после возврата из настроек) — проигрываем анимацию цифр. */
	@Override
	public void onDisplayed() {
		super.onDisplayed();
		long now = System.currentTimeMillis();
		this.openTimeMs = now;
		if (this.data != null) {
			this.readyTimeMs = now;
		}
	}

	/** Данные из памяти показываются сразу, без ожидания сайта. */
	private void startLoading(boolean force) {
		// Серверный рейтинг доступен только через /stats — просим его параллельно с сайтом.
		ProfileStats.request(this.requestedName, force);
		if (!force) {
			ProfileData cached = ProfileCache.profile(this.requestedName);
			if (cached != null) {
				CherryProfileClient.LOGGER.info("Профиль {}: взят из памяти", this.requestedName);
				applyProfile(cached, false);
			}
		}
		if (this.data == null) {
			fetchProfile();
		}
		loadExtra(force);
	}

	private void fetchProfile() {
		CherryProfileClient.LOGGER.info("Профиль {}: начинаю загрузку с cherry.pizza", this.requestedName);
		ProfileApi.load(this.requestedName,
				profile -> MinecraftClient.getInstance().execute(() -> {
					if (MinecraftClient.getInstance().currentScreen != this) {
						CherryProfileClient.LOGGER.info("Профиль {}: окно уже закрыто, данные отброшены",
								this.requestedName);
						return;
					}
					ProfileCache.putProfile(this.requestedName, profile);
					applyProfile(profile, false);
				}),
				error -> MinecraftClient.getInstance().execute(() -> {
					CherryProfileClient.LOGGER.warn("Профиль {}: ошибка загрузки — {}", this.requestedName, error);
					if (MinecraftClient.getInstance().currentScreen != this) {
						return;
					}
					this.errorMessage = error;
					this.state = State.ERROR;
				}));
	}

	private void applyProfile(ProfileData profile, boolean showInstantly) {
		this.data = profile;
		this.state = State.READY;
		this.readyTimeMs = showInstantly ? System.currentTimeMillis() - COUNT_MS : System.currentTimeMillis();
		CherryProfileClient.LOGGER.info(
				"Профиль {}: загружен — верхний ник '{}', нижний ник '{}', тип {}, плашка '{}', kill {}, death {}, playtime {} мин, регистрация {}, аватар {}",
				this.requestedName, profile.topName(), profile.bottomName(), profile.accountType(),
				profile.badgeText(), profile.kills(), profile.deaths(), profile.playtimeMinutes(),
				profile.registeredDateText(),
				profile.avatarUrl() == null ? "нет" : profile.avatarUrl());
		requestAvatar(profile.avatarUrl());
	}

	/** Клан и страна приходят с другого сайта — грузим их отдельно, чтобы не тормозить окно. */
	private void loadExtra(boolean force) {
		if (!force) {
			Optional<PlayerExtra> cached = ProfileCache.extra(this.requestedName);
			if (cached != null) {
				applyExtra(cached.orElse(null));
			}
		}
		if (this.extraLoaded) {
			return;
		}

		Cm2Api.load(this.requestedName,
				value -> MinecraftClient.getInstance().execute(() -> {
					ProfileCache.putExtra(this.requestedName, value);
					if (MinecraftClient.getInstance().currentScreen != this) {
						return;
					}
					applyExtra(value);
					if (value == null) {
						CherryProfileClient.LOGGER.info("Профиль {}: на cm2news профиля нет, клан и страна не показаны",
								this.requestedName);
					} else {
						CherryProfileClient.LOGGER.info("Профиль {}: cm2news — клан '{}', роль в клане '{}', страна '{}', роль '{}'",
								this.requestedName, value.clanName(), value.clanRole(), value.country(), value.role());
					}
				}),
				error -> CherryProfileClient.LOGGER.warn("Профиль {}: cm2news не ответил — {}",
						this.requestedName, error));
	}

	private void applyExtra(PlayerExtra value) {
		this.extra = value;
		this.extraLoaded = true;
		if (value == null) {
			return;
		}
		if (value.hasBackground()) {
			requestBackground(value.hasBackgroundPoster() ? value.backgroundPosterUrl() : value.backgroundUrl());
		}
		if (value.hasFrame()) {
			requestFrame(value.avatarFrameUrl());
		}
		if (value.hasCountry()) {
			requestFlag(value.countryCode());
		}
	}

	private void requestBackground(String url) {
		if (this.backgroundRequested || url == null) {
			return;
		}
		byte[] cached = ProfileCache.avatar(url);
		if (cached != null) {
			applyBackground(cached, url);
			return;
		}
		this.backgroundRequested = true;
		ProfileApi.loadImage(url,
				bytes -> MinecraftClient.getInstance().execute(() -> {
					ProfileCache.putAvatar(url, bytes);
					applyBackground(bytes, url);
				}),
				error -> CherryProfileClient.LOGGER.warn("Профиль {}: фон не загружен — {}",
						this.requestedName, error));
	}

	private void applyBackground(byte[] bytes, String url) {
		try {
			NativeImage image = readImage(bytes, url);
			if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
				if (image != null) image.close();
				return;
			}
			if (this.backgroundId != null) {
				MinecraftClient.getInstance().getTextureManager().destroyTexture(this.backgroundId);
				this.backgroundId = null;
			}
			Identifier id = Identifier.of(CherryProfileClient.MOD_ID, "background/" + TEXTURE_COUNTER.incrementAndGet());
			MinecraftClient.getInstance().getTextureManager()
					.registerTexture(id, new NativeImageBackedTexture(() -> "cherryprof-background", image));
			this.backgroundWidth = image.getWidth();
			this.backgroundHeight = image.getHeight();
			this.backgroundId = id;
		} catch (Exception e) {
			CherryProfileClient.LOGGER.warn("Не удалось подготовить фон профиля: {}", e.toString());
		}
	}

	private void requestFrame(String url) {
		if (this.frameRequested || url == null) {
			return;
		}
		byte[] cached = ProfileCache.avatar(url);
		if (cached != null) {
			applyFrame(cached, url);
			return;
		}
		this.frameRequested = true;
		ProfileApi.loadImage(url,
				bytes -> MinecraftClient.getInstance().execute(() -> {
					ProfileCache.putAvatar(url, bytes);
					applyFrame(bytes, url);
				}),
				error -> CherryProfileClient.LOGGER.warn("Профиль {}: рамка не загружена — {}",
						this.requestedName, error));
	}

	private void applyFrame(byte[] bytes, String url) {
		try {
			NativeImage image = readImage(bytes, url);
			if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
				if (image != null) image.close();
				return;
			}
			if (this.frameId != null) {
				MinecraftClient.getInstance().getTextureManager().destroyTexture(this.frameId);
				this.frameId = null;
			}
			Identifier id = Identifier.of(CherryProfileClient.MOD_ID, "frame/" + TEXTURE_COUNTER.incrementAndGet());
			MinecraftClient.getInstance().getTextureManager()
					.registerTexture(id, new NativeImageBackedTexture(() -> "cherryprof-frame", image));
			this.frameWidth = image.getWidth();
			this.frameHeight = image.getHeight();
			this.frameId = id;
		} catch (Exception e) {
			CherryProfileClient.LOGGER.warn("Не удалось подготовить рамку профиля: {}", e.toString());
		}
	}

	private void requestFlag(String countryCode) {
		if (this.flagRequested || countryCode == null || countryCode.isBlank()) {
			return;
		}
		String code = countryCode.trim().toLowerCase(Locale.ROOT);
		this.flagCode = code;
		// Флаги отдаются статикой cm2news: /static/flags/16x12/<code>.png
		String url = "https://cm2news.xyz/static/flags/16x12/" + code + ".png";
		byte[] cached = ProfileCache.avatar(url);
		if (cached != null) {
			applyFlag(cached, url);
			return;
		}
		this.flagRequested = true;
		ProfileApi.loadImage(url,
				bytes -> MinecraftClient.getInstance().execute(() -> {
					ProfileCache.putAvatar(url, bytes);
					applyFlag(bytes, url);
				}),
				error -> CherryProfileClient.LOGGER.debug("Профиль {}: флаг {} не загружен — {}",
						this.requestedName, code, error));
	}

	private void applyFlag(byte[] bytes, String url) {
		try {
			NativeImage image = readImage(bytes, url);
			if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
				if (image != null) image.close();
				return;
			}
			if (this.flagId != null) {
				MinecraftClient.getInstance().getTextureManager().destroyTexture(this.flagId);
				this.flagId = null;
			}
			Identifier id = Identifier.of(CherryProfileClient.MOD_ID, "flag/" + TEXTURE_COUNTER.incrementAndGet());
			MinecraftClient.getInstance().getTextureManager()
					.registerTexture(id, new NativeImageBackedTexture(() -> "cherryprof-flag", image));
			this.flagWidth = image.getWidth();
			this.flagHeight = image.getHeight();
			this.flagId = id;
		} catch (Exception e) {
			CherryProfileClient.LOGGER.debug("Не удалось подготовить флаг: {}", e.toString());
		}
	}

	/** Извлекает первый кадр видео через ffmpeg, если он установлен на ПК. */
	private byte[] extractFrameWithFfmpeg(byte[] bytes, String url) {
		java.nio.file.Path input = null;
		java.nio.file.Path output = null;
		try {
			String ext = extension(url);
			input = Files.createTempFile("cherryprof-video-", ext);
			Files.write(input, bytes);
			output = Files.createTempFile("cherryprof-frame-", ".png");
			Files.deleteIfExists(output);

			ProcessBuilder pb = new ProcessBuilder("ffmpeg", "-y", "-i", input.toString(),
					"-frames:v", "1", "-q:v", "2", output.toString());
			pb.redirectErrorStream(true);
			Process process = pb.start();
			boolean finished = process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS);
			if (!finished) {
				process.destroyForcibly();
				return null;
			}
			if (process.exitValue() != 0 || !Files.exists(output) || Files.size(output) == 0) {
				return null;
			}
			return Files.readAllBytes(output);
		} catch (Exception e) {
			String msg = e.toString();
			if (msg.contains("Cannot run program \"ffmpeg\"") || msg.contains("No such file")) {
				CherryProfileClient.LOGGER.debug("ffmpeg не найден, кадр видео-фона не извлечён");
			} else {
				CherryProfileClient.LOGGER.warn("Не удалось извлечь кадр через ffmpeg: {}", msg);
			}
			return null;
		} finally {
			try {
				if (input != null) Files.deleteIfExists(input);
			} catch (Exception ignored) {
			}
			try {
				if (output != null) Files.deleteIfExists(output);
			} catch (Exception ignored) {
			}
		}
	}

	private String extension(String url) {
		if (url == null) {
			return ".bin";
		}
		String path = url;
		int q = path.indexOf('?');
		if (q >= 0) {
			path = path.substring(0, q);
		}
		int dot = path.lastIndexOf('.');
		if (dot < 0 || dot < path.lastIndexOf('/')) {
			return ".bin";
		}
		String ext = path.substring(dot);
		if (ext.length() > 6) {
			return ".bin";
		}
		return ext;
	}

	/** Читает PNG/JPEG, а для GIF берёт первый кадр через ImageIO. */
	private NativeImage readImage(byte[] bytes, String url) throws Exception {
		try {
			return NativeImage.read(new ByteArrayInputStream(bytes));
		} catch (Exception first) {
			BufferedImage buffered = ImageIO.read(new ByteArrayInputStream(bytes));
			if (buffered != null) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				ImageIO.write(buffered, "png", out);
				return NativeImage.read(new ByteArrayInputStream(out.toByteArray()));
			}
			// Видео: пробуем извлечь первый кадр через ffmpeg, если он установлен.
			byte[] png = extractFrameWithFfmpeg(bytes, url);
			if (png != null) {
				return NativeImage.read(new ByteArrayInputStream(png));
			}
			throw first;
		}
	}

	private void requestAvatar(String url) {
		if (this.avatarRequested) {
			return;
		}

		if (url == null) {
			CherryProfileClient.LOGGER.warn("Профиль {}: у аккаунта нет mailSha256, аватар не загружаю",
					this.requestedName);
			return;
		}

		byte[] cached = ProfileCache.avatar(url);
		if (cached != null) {
			CherryProfileClient.LOGGER.info("Профиль {}: аватар взят из памяти ({} байт)",
					this.requestedName, cached.length);
			applyAvatar(cached);
			return;
		}

		this.avatarRequested = true;
		ProfileApi.loadImage(url,
				bytes -> MinecraftClient.getInstance().execute(() -> {
					ProfileCache.putAvatar(url, bytes);
					applyAvatar(bytes);
				}),
				error -> CherryProfileClient.LOGGER.warn("Профиль {}: аватар не загружен — {}",
						this.requestedName, error));
	}

	private void applyAvatar(byte[] bytes) {
		// url не нужен: аватар всегда PNG с Gravatar.
		try {
			NativeImage image = readImage(bytes, null);
			if (image == null) {
				CherryProfileClient.LOGGER.warn("Профиль {}: сайт вернул файл, который не читается как PNG",
						this.requestedName);
				return;
			}

			int imageWidth = image.getWidth();
			int imageHeight = image.getHeight();
			if (imageWidth <= 0 || imageHeight <= 0) {
				CherryProfileClient.LOGGER.warn("Профиль {}: пустое изображение ({}x{})",
						this.requestedName, imageWidth, imageHeight);
				image.close();
				return;
			}

			if (this.avatarId != null) {
				MinecraftClient.getInstance().getTextureManager().destroyTexture(this.avatarId);
				this.avatarId = null;
			}

			Identifier id = Identifier.of(CherryProfileClient.MOD_ID, "avatar/" + TEXTURE_COUNTER.incrementAndGet());
			MinecraftClient.getInstance().getTextureManager()
					.registerTexture(id, new NativeImageBackedTexture(() -> "cherryprof-avatar", image));

			this.avatarWidth = imageWidth;
			this.avatarHeight = imageHeight;
			this.avatarId = id;
			CherryProfileClient.LOGGER.info("Профиль {}: аватар готов ({}x{}, {} байт)",
					this.requestedName, imageWidth, imageHeight, bytes.length);
		} catch (Exception e) {
			CherryProfileClient.LOGGER.warn("Не удалось подготовить аватар профиля", e);
		}
	}

	/** Масштаб окна: подстраивается под экран и умножается на размер из настроек. */
	private float uiScale() {
		float fit = Math.min(1.0F, Math.min((this.height - 20) / (float) PANEL_HEIGHT,
				(this.width - 20) / (float) PANEL_WIDTH));
		return Math.max(0.4F, fit * ProfileConfig.get().uiScale());
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
		long now = System.currentTimeMillis();

		// Плавное появление: затемнение и карточка проявляются, карточка чуть выезжает снизу.
		float fade = easeOutCubic(MathHelper.clamp(
				(now - this.openTimeMs) / (float) WINDOW_FADE_MS, 0.0F, 1.0F));
		this.windowAlpha = fade;

		context.fill(0, 0, this.width, this.height, withAlpha(0x99000000, fade));

		float scale = uiScale();
		int slide = Math.round((1.0F - fade) * 10.0F);
		this.panelScale = scale;
		this.panelX = (this.width - PANEL_WIDTH * scale) / 2.0F;
		this.panelY = (this.height - PANEL_HEIGHT * scale) / 2.0F + slide;

		float mouseLocalX = (mouseX - this.panelX) / scale;
		float mouseLocalY = (mouseY - this.panelY) / scale;

		context.getMatrices().pushMatrix();
		context.getMatrices().translate(this.panelX, this.panelY);
		context.getMatrices().scale(scale, scale);

		renderCard(context, 0, 0);

		switch (this.state) {
			case LOADING -> renderLoading(context, 0, 0);
			case ERROR -> renderError(context, 0, 0);
			case READY -> renderProfile(context, 0, 0, now, mouseLocalX, mouseLocalY);
		}

		renderSettingsButton(context, 0, 0, Math.round(mouseLocalX), Math.round(mouseLocalY));
		renderCopyButton(context, 0, 0, Math.round(mouseLocalX), Math.round(mouseLocalY));
		text(context, Lang.get("cherryprof.common.close"), CONTENT_RIGHT - scaledWidth(Lang.get("cherryprof.common.close"), 1.0F),
				214, 1.0F, HINT_COLOR);

		context.getMatrices().popMatrix();
	}

	private void renderCard(DrawContext context, int x, int y) {
		// Тень, фон и рамка карточки.
		context.fill(x + 2, y + 2, x + PANEL_WIDTH + 2, y + PANEL_HEIGHT + 2, bg(0x66000000));
		if (this.backgroundId != null && this.backgroundWidth > 0 && this.backgroundHeight > 0) {
			context.drawTexture(RenderPipelines.GUI_TEXTURED, this.backgroundId, x, y, 0.0F, 0.0F,
					PANEL_WIDTH, PANEL_HEIGHT, this.backgroundWidth, this.backgroundHeight,
					this.backgroundWidth, this.backgroundHeight, 0xFFFFFFFF);
			// Затемнение (dim).
			int dim = this.extra != null && this.extra.backgroundDim() != null ? this.extra.backgroundDim() : 35;
			context.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT,
					withAlpha(0xFF000000, (dim / 100.0F) * this.windowAlpha));
			// Стеклянный слой (glass).
			boolean glass = this.extra == null || this.extra.backgroundGlass() == null || this.extra.backgroundGlass();
			if (glass) {
				int opacity = this.extra != null && this.extra.backgroundGlassOpacity() != null
						? this.extra.backgroundGlassOpacity() : 45;
				context.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT,
						withAlpha(0xFF101820, (opacity / 100.0F) * this.windowAlpha));
			}
		} else {
			context.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, bg(bgRight()));
			context.fill(x, y, x + LEFT_WIDTH, y + PANEL_HEIGHT, bg(bgLeft()));
		}

		context.fill(x, y, x + PANEL_WIDTH, y + 1, bg(borderColor()));
		context.fill(x, y + PANEL_HEIGHT - 1, x + PANEL_WIDTH, y + PANEL_HEIGHT, bg(borderColor()));
		context.fill(x, y, x + 1, y + PANEL_HEIGHT, bg(borderColor()));
		context.fill(x + PANEL_WIDTH - 1, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, bg(borderColor()));
		context.fill(x + LEFT_WIDTH, y, x + LEFT_WIDTH + 1, y + PANEL_HEIGHT, bg(dividerColor()));

		// Верхняя строка правой колонки.
		text(context, Lang.get("cherryprof.profile.header"), x + CONTENT_LEFT, y + 12, 1.0F, LABEL_COLOR);
		String brand = Lang.get("cherryprof.profile.brand");
		// Бренд не должен наезжать на кнопку копирования: оставляем зазор слева от неё.
		text(context, brand, x + COPY_OFFSET_X - 6 - scaledWidth(brand, 1.0F), y + 12, 1.0F, accent());
		context.fill(x + CONTENT_LEFT, y + 26, x + CONTENT_RIGHT, y + 27, bg(dividerColor()));
	}

	private void renderLoading(DrawContext context, int x, int y) {
		String line = Lang.get("cherryprof.profile.loading", this.requestedName);
		centeredText(context, line, x + PANEL_WIDTH / 2, y + PANEL_HEIGHT / 2 - 4, 1.0F, LABEL_COLOR);
	}

	private void renderError(DrawContext context, int x, int y) {
		centeredText(context, Lang.get("cherryprof.profile.error.title"), x + PANEL_WIDTH / 2, y + 96, 1.0F,
				WARN_COLOR);
		centeredText(context, this.errorMessage, x + PANEL_WIDTH / 2, y + 112, 1.0F, LABEL_COLOR);

		int bx = x + PANEL_WIDTH / 2 - RETRY_WIDTH / 2;
		int by = y + 128;
		context.fill(bx, by, bx + RETRY_WIDTH, by + RETRY_HEIGHT, bg(fieldBg()));
		border(context, bx, by, RETRY_WIDTH, RETRY_HEIGHT, bg(accent()));
		String retry = Lang.get("cherryprof.profile.retry");
		centeredText(context, retry, x + PANEL_WIDTH / 2, by + 6, 1.0F, accent());
	}

	private void renderProfile(DrawContext context, int x, int y, long now, float mouseX, float mouseY) {
		renderAvatar(context, x, y, contentAlpha(now, 0));
		renderNames(context, x, y, now);
		renderRating(context, x, y, now);
		if (ProfileConfig.get().showStats()) {
			renderStats(context, x, y, now, mouseX, mouseY);
		}
		if (ProfileConfig.get().showClan()) {
			renderExtraLeft(context, x, y, contentAlpha(now, 4));
		}
		renderCompareButton(context, x, y, Math.round(mouseX), Math.round(mouseY), contentAlpha(now, 5));
		renderUpdated(context, x, y, now);
		if (now < this.copiedUntil) {
			centeredText(context, Lang.get("cherryprof.profile.copied"), x + LEFT_WIDTH / 2, y + 217, 1.0F,
					GOOD_COLOR, this.windowAlpha);
		}
		// renderTooltip(context, x, y, mouseX, mouseY); // Disabled tooltips (всратые ужс)
	}

	private void renderAvatar(DrawContext context, int x, int y, float alpha) {
		int boxX = x + AVATAR_X;
		int boxY = y + AVATAR_Y;

		context.fill(boxX - 1, boxY - 1, boxX + AVATAR_SIZE + 1, boxY + AVATAR_SIZE + 1, bg(withAlpha(dividerColor(), alpha)));

		if (this.avatarId != null && this.avatarWidth > 0 && this.avatarHeight > 0) {
			// Кроп по центру, чтобы фото осталось квадратным.
			int sourceSize = Math.min(this.avatarWidth, this.avatarHeight);
			float sourceU = (this.avatarWidth - sourceSize) / 2.0F;
			float sourceV = (this.avatarHeight - sourceSize) / 2.0F;

			context.drawTexture(RenderPipelines.GUI_TEXTURED, this.avatarId, boxX, boxY, sourceU, sourceV,
					AVATAR_SIZE, AVATAR_SIZE, sourceSize, sourceSize,
					this.avatarWidth, this.avatarHeight, withAlpha(0xFFFFFFFF, alpha));
		} else {
			// Фото нет: рисуем первую букву ника на фоне плашки.
			context.fill(boxX, boxY, boxX + AVATAR_SIZE, boxY + AVATAR_SIZE, bg(withAlpha(fieldBg(), alpha)));
			String name = this.data == null ? "?" : this.data.bottomName();
			String letter = name == null || name.isBlank() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
			centeredText(context, letter, boxX + AVATAR_SIZE / 2, boxY + AVATAR_SIZE / 2 - 14, 4.0F, accent(), alpha);
		}

		// Рамка аватара поверх фото. На сайте рамка — картинка 224x224,
		// нарисованная по центру поверх аватара 180x180 в натуральном размере
		// (выходит за края примерно на 22px с каждой стороны). Держим тот же масштаб.
		if (this.frameId != null && this.frameWidth > 0 && this.frameHeight > 0) {
			float scale = (float) AVATAR_SIZE / 180.0F;
			int drawW = Math.round(this.frameWidth * scale);
			int drawH = Math.round(this.frameHeight * scale);
			int fx = boxX + (AVATAR_SIZE - drawW) / 2;
			int fy = boxY + (AVATAR_SIZE - drawH) / 2;
			context.drawTexture(RenderPipelines.GUI_TEXTURED, this.frameId, fx, fy, 0.0F, 0.0F,
					drawW, drawH, this.frameWidth, this.frameHeight,
					this.frameWidth, this.frameHeight, withAlpha(0xFFFFFFFF, alpha));
		}
	}

	private void renderNames(DrawContext context, int x, int y, long now) {
		int centerX = x + LEFT_WIDTH / 2;
		float alpha = contentAlpha(now, 1);

		// Дата регистрации — прямо под фото.
		String date = this.data.registeredDateText();
		String dateLine = "—".equals(date) ? Lang.get("cherryprof.profile.unknownDate")
				: Lang.get("cherryprof.profile.registered", date);
		centeredText(context, dateLine, centerX, y + REG_DATE_Y, 1.0F, HINT_COLOR, alpha);

		String top = fit(this.data.topName(), LEFT_WIDTH - 14, 2.0F);
		centeredText(context, top, centerX, y + TOP_NAME_Y, 2.0F, TEXT_COLOR, alpha);

		// Никнейм + статус справа от него (под дисплейнеймом).
		String bottom = this.data.bottomName();
		String badge = this.data.badgeText();
		if (badge == null) {
			centeredText(context, fit(bottom, LEFT_WIDTH - 14, 1.0F), centerX, y + BOTTOM_NAME_Y, 1.0F, LABEL_COLOR, alpha);
			return;
		}

		int gap = 5;
		int chipWidth = this.textRenderer.getWidth(badge) + 8;
		int nickMax = Math.max(24, LEFT_WIDTH - 14 - chipWidth - gap);
		bottom = fit(bottom, nickMax, 1.0F);
		int nickWidth = this.textRenderer.getWidth(bottom);
		int total = nickWidth + gap + chipWidth;
		int startX = centerX - total / 2;
		text(context, bottom, startX, y + BOTTOM_NAME_Y, 1.0F, LABEL_COLOR, alpha);

		int chipX = startX + nickWidth + gap;
		int chipY = y + BOTTOM_NAME_Y - 2;
		context.fill(chipX, chipY, chipX + chipWidth, chipY + 12, bg(withAlpha(chipBg(), alpha)));
		context.fill(chipX, chipY + 11, chipX + chipWidth, chipY + 12, withAlpha(accent(), alpha));
		text(context, badge, chipX + 4, chipY + 2, 1.0F, accent(), alpha);
	}

	/** Клан и страна — компактной строкой под ником. */
	private void renderExtraLeft(DrawContext context, int x, int y, float alpha) {
		int centerX = x + LEFT_WIDTH / 2;
		int rowY = y + EXTRA_LEFT_Y;

		if (this.extra == null) {
			centeredText(context, Lang.get("cherryprof.profile.noClanData"), centerX, rowY, 1.0F, HINT_COLOR, alpha);
			return;
		}

		String country = this.extra.countryCode();
		String clan = this.extra.hasClan() ? this.extra.clanText() : Lang.get("cherryprof.profile.noClan");
		boolean hasFlag = country != null && this.flagId != null && this.flagWidth > 0 && this.flagHeight > 0
				&& this.flagCode != null && this.flagCode.equalsIgnoreCase(country);
		int flagW = 0;
		int flagH = 10;
		if (hasFlag) {
			flagW = Math.max(10, Math.round(flagH * (this.flagWidth / (float) this.flagHeight)));
		}
		int chipWidth = country == null ? 0 : (hasFlag ? flagW : this.textRenderer.getWidth(country) + 7);
		int gap = country == null ? 0 : 6;
		int clanWidth = this.textRenderer.getWidth(clan);
		int totalWidth = chipWidth + gap + clanWidth;
		if (totalWidth > LEFT_WIDTH - 14) {
			clan = fit(clan, Math.max(24, LEFT_WIDTH - 14 - chipWidth - gap), 1.0F);
			clanWidth = this.textRenderer.getWidth(clan);
			totalWidth = chipWidth + gap + clanWidth;
		}

		int cursor = centerX - totalWidth / 2;
		if (country != null) {
			if (hasFlag) {
				int fy = rowY - 1;
				context.fill(cursor - 1, fy - 1, cursor + flagW + 1, fy + flagH + 1, bg(withAlpha(dividerColor(), alpha)));
				context.drawTexture(RenderPipelines.GUI_TEXTURED, this.flagId, cursor, fy, 0.0F, 0.0F,
						flagW, flagH, this.flagWidth, this.flagHeight,
						this.flagWidth, this.flagHeight, withAlpha(0xFFFFFFFF, alpha));
			} else {
				context.fill(cursor, rowY - 2, cursor + chipWidth, rowY + 11, bg(withAlpha(fieldBg(), alpha)));
				text(context, country, cursor + 3, rowY, 1.0F, 0xFFB9C6D2, alpha);
			}
			cursor += chipWidth + gap;
		}
		text(context, clan, cursor, rowY, 1.0F, this.extra.hasClan() ? accent() : HINT_COLOR, alpha);
	}

	/** Кнопка «Сравнить»: открывает окно сравнения с самим игроком. */
	private void renderCompareButton(DrawContext context, int x, int y, int mouseX, int mouseY, float alpha) {
		int bx = x + COMPARE_X;
		int by = y + COMPARE_Y;
		boolean hovered = mouseX >= COMPARE_X && mouseX < COMPARE_X + COMPARE_WIDTH
				&& mouseY >= COMPARE_Y && mouseY < COMPARE_Y + COMPARE_HEIGHT;
		context.fill(bx, by, bx + COMPARE_WIDTH, by + COMPARE_HEIGHT,
				bg(withAlpha(hovered ? accent() : fieldBg(), alpha)));
		border(context, bx, by, COMPARE_WIDTH, COMPARE_HEIGHT,
				bg(withAlpha(hovered ? accent() : borderColor(), alpha)));
		String label = Lang.get("cherryprof.profile.compare");
		centeredText(context, label, x + LEFT_WIDTH / 2, by + 4, 1.0F, hovered ? 0xFF10161C : TEXT_COLOR, alpha);
	}

	private void renderRating(DrawContext context, int x, int y, long now) {
		if (ProfileConfig.get().kdStyle() == ProfileConfig.KdStyle.ARC) {
			renderRatingArc(context, x, y, now);
		} else {
			renderRatingBar(context, x, y, now);
		}
	}

	/** Полоса K/D: зелёная доля убийств, красная — смертей, числа по краям. */
	private void renderRatingBar(DrawContext context, int x, int y, long now) {
		float alpha = contentAlpha(now, 2);
		float count = countProgress(now);

		int left = x + CONTENT_LEFT;
		int right = x + CONTENT_RIGHT;

		String kd = String.format(Locale.ROOT, "%.2f", this.data.kd() * count);
		centeredText(context, kd, x + CONTENT_MIDDLE, y + 32, 2.5F, TEXT_COLOR, alpha);
		centeredText(context, Lang.get("cherryprof.profile.kd"), x + CONTENT_MIDDLE, y + 55, 1.0F, LABEL_COLOR,
				alpha);

		// Полоса: зелёная доля убийств, красная — смертей.
		int barY = y + 66;
		int barHeight = 10;
		frame(context, left, barY, right - left, barHeight, alpha);

		long total = this.data.kills() + this.data.deaths();
		float killShare = total <= 0 ? 0.5F : this.data.kills() / (float) total;

		int innerLeft = left + 2;
		int innerRight = right - 2;
		int innerY = barY + 2;
		int innerHeight = barHeight - 4;
		int innerWidth = innerRight - innerLeft;
		int filled = Math.round(innerWidth * killShare * count);

		context.fill(innerLeft, innerY, innerRight, innerY + innerHeight, withAlpha(0xFF8C3A3F, alpha));
		context.fill(innerLeft, innerY, innerLeft + filled, innerY + innerHeight, withAlpha(GOOD_COLOR, alpha));
		context.fill(innerLeft, innerY, innerLeft + innerWidth, innerY + 1, withAlpha(0x33FFFFFF, alpha));

		// Слева зелёным — убийства, справа красным — смерти.
		String kills = formatCount(Math.round(this.data.kills() * count));
		text(context, kills, left, y + 80, 1.5F, GOOD_COLOR, alpha);
		text(context, Lang.get("cherryprof.profile.kills"), left, y + 94, 1.0F, GOOD_COLOR, alpha);

		String deaths = formatCount(Math.round(this.data.deaths() * count));
		text(context, deaths, right - scaledWidth(deaths, 1.5F), y + 80, 1.5F, WARN_COLOR, alpha);
		text(context, Lang.get("cherryprof.profile.deaths"), right - scaledWidth(Lang.get("cherryprof.profile.deaths"), 1.0F),
				y + 94, 1.0F, WARN_COLOR, alpha);

		context.fill(left, y + 104, right, y + 105, bg(withAlpha(dividerColor(), alpha)));
	}

	/** Дуга K/D: полукруг, слева зелёные убийства, справа красные смерти. */
	private void renderRatingArc(DrawContext context, int x, int y, long now) {
		float alpha = contentAlpha(now, 2);
		float count = countProgress(now);

		int left = x + CONTENT_LEFT;
		int right = x + CONTENT_RIGHT;
		int centerX = x + CONTENT_MIDDLE;
		int centerY = y + ARC_CENTER_Y;

		long total = this.data.kills() + this.data.deaths();
		float boundary = total <= 0 ? 90.0F
				: 180.0F * (this.data.kills() / (float) total);
		// Заполнение идёт с двух концов навстречу друг другу.
		renderArcTexture(context, centerX - ARC_TEX_WIDTH / 2,
				centerY - (ARC_TEX_HEIGHT - ARC_TEX_MARGIN), count, boundary, alpha);

		String kd = String.format(Locale.ROOT, "%.2f", this.data.kd() * count);
		centeredText(context, kd, centerX, y + 54, 2.5F, TEXT_COLOR, alpha);
		centeredText(context, Lang.get("cherryprof.profile.kd"), centerX, y + 78, 1.0F, LABEL_COLOR, alpha);

		String kills = formatCount(Math.round(this.data.kills() * count));
		text(context, kills, left, y + 44, 1.5F, GOOD_COLOR, alpha);
		text(context, Lang.get("cherryprof.profile.kills"), left, y + 62, 1.0F, GOOD_COLOR, alpha);

		String deaths = formatCount(Math.round(this.data.deaths() * count));
		text(context, deaths, right - scaledWidth(deaths, 1.5F), y + 44, 1.5F, WARN_COLOR, alpha);
		text(context, Lang.get("cherryprof.profile.deaths"), right - scaledWidth(Lang.get("cherryprof.profile.deaths"), 1.0F),
				y + 62, 1.0F, WARN_COLOR, alpha);

		context.fill(left, y + 104, right, y + 105, bg(withAlpha(dividerColor(), alpha)));
	}

	/**
	 * Рисует дугу K/D из текстуры с суперсэмплингом: она перерисовывается только
	 * когда меняются прогресс, цвета или прозрачность.
	 */
	private void renderArcTexture(DrawContext context, int left, int top,
			float count, float boundary, float alpha) {
		int track = trackColor();
		int good = GOOD_COLOR;
		int warn = WARN_COLOR;
		if (this.arcId == null) {
			NativeImage image = new NativeImage(NativeImage.Format.RGBA,
					ARC_TEX_WIDTH, ARC_TEX_HEIGHT, false);
			Identifier id = Identifier.of(CherryProfileClient.MOD_ID,
					"arc/" + TEXTURE_COUNTER.incrementAndGet());
			NativeImageBackedTexture texture = new NativeImageBackedTexture(() -> "cherryprof-arc", image);
			MinecraftClient.getInstance().getTextureManager().registerTexture(id, texture);
			this.arcId = id;
			this.arcTexture = texture;
			this.arcLastCount = -1.0F;
		}
		if (alpha <= 0.001F) {
			return;
		}
		boolean changed = Math.abs(count - this.arcLastCount) > 0.0005F
				|| Math.abs(boundary - this.arcLastBoundary) > 0.01F
				|| Math.abs(alpha - this.arcLastAlpha) > 0.0001F
				|| track != this.arcLastTrack || good != this.arcLastGood || warn != this.arcLastWarn;
		if (changed) {
			ARC_RASTERIZER.render(count, boundary, track, good, warn, alpha, this.arcPixels);
			NativeImage pixels = this.arcTexture.getImage();
			for (int py = 0; py < ARC_TEX_HEIGHT; py++) {
				int row = py * ARC_TEX_WIDTH;
				for (int px = 0; px < ARC_TEX_WIDTH; px++) {
					pixels.setColorArgb(px, py, this.arcPixels[row + px]);
				}
			}
			this.arcTexture.upload();
			this.arcLastCount = count;
			this.arcLastBoundary = boundary;
			this.arcLastAlpha = alpha;
			this.arcLastTrack = track;
			this.arcLastGood = good;
			this.arcLastWarn = warn;
		}
		context.drawTexture(RenderPipelines.GUI_TEXTURED, this.arcId, left, top, 0.0F, 0.0F,
				ARC_TEX_WIDTH, ARC_TEX_HEIGHT, ARC_TEX_WIDTH, ARC_TEX_HEIGHT,
				ARC_TEX_WIDTH, ARC_TEX_HEIGHT, 0xFFFFFFFF);
	}

	/** Полупрозрачная кнопка с шестерёнкой — открывает настройки. */
	private void renderSettingsButton(DrawContext context, int x, int y, int mouseX, int mouseY) {
		int bx = x + GEAR_OFFSET_X;
		int by = y + GEAR_OFFSET_Y;
		boolean hovered = mouseX >= bx && mouseX < bx + GEAR_SIZE
				&& mouseY >= by && mouseY < by + GEAR_SIZE;

		// Полупрозрачная кнопка: альфа остаётся, меняется только оттенок.
		int background = withAlpha(fieldBg(), hovered ? 0.80F : 0.60F);
		context.fill(bx, by, bx + GEAR_SIZE, by + GEAR_SIZE, bg(background));
		border(context, bx, by, GEAR_SIZE, GEAR_SIZE, withAlpha(hovered ? accent() : borderColor(), this.windowAlpha));

		int iconColor = hovered ? accent() : 0xFFB9C6D2;
		renderGear(context, bx + GEAR_SIZE / 2, by + GEAR_SIZE / 2, withAlpha(iconColor, this.windowAlpha));
	}

	/** Шестерёнка — картинка из ресурсов, подкрашенная цветом интерфейса. */
	private void renderGear(DrawContext context, int centerX, int centerY, int color) {
		int left = centerX - GEAR_ICON_SIZE / 2;
		int top = centerY - GEAR_ICON_SIZE / 2;
		context.drawTexture(RenderPipelines.GUI_TEXTURED, GEAR_TEXTURE, left, top, 0.0F, 0.0F,
				GEAR_ICON_SIZE, GEAR_ICON_SIZE, GEAR_TEXTURE_SIZE, GEAR_TEXTURE_SIZE,
				GEAR_TEXTURE_SIZE, GEAR_TEXTURE_SIZE, color);
	}

	/** Цвет интерфейса из настроек. */
	private int accent() {
		return ProfileConfig.get().accent();
	}

	/** Фон левой колонки. */
	private int bgLeft() {
		return ProfileConfig.get().shade(0.55F, 0.075F);
	}

	/** Фон правой колонки. */
	private int bgRight() {
		return ProfileConfig.get().shade(0.45F, 0.11F);
	}

	/** Внешняя рамка окна. */
	private int borderColor() {
		return ProfileConfig.get().shade(0.35F, 0.18F);
	}

	/** Разделители и линии. */
	private int dividerColor() {
		return ProfileConfig.get().shade(0.40F, 0.11F);
	}

	/** Фон плашек статистики. */
	private int boxBg() {
		return ProfileConfig.get().shade(0.50F, 0.07F);
	}

	/** Рамка плашек статистики. */
	private int boxBorder() {
		return ProfileConfig.get().shade(0.30F, 0.20F);
	}

	/** Пустая часть дуги K/D. */
	private int trackColor() {
		return ProfileConfig.get().shade(0.35F, 0.20F);
	}

	/** Фон плашки статуса под фото. */
	private int chipBg() {
		return ProfileConfig.get().shade(0.55F, 0.16F);
	}

	/** Фон кнопки настроек и плашки страны. */
	private int fieldBg() {
		return ProfileConfig.get().shade(0.40F, 0.16F);
	}

	private void renderStats(DrawContext context, int x, int y, long now, float mouseX, float mouseY) {
		float alpha = contentAlpha(now, 3);
		float count = countProgress(now);

		long shownMinutes = Math.round(this.data.playtimeMinutes() * count);

		statBox(context, x + CONTENT_LEFT, y + STAT_ROW_1_Y, "cherryprof.profile.accuracy",
				String.format(Locale.ROOT, "%.1f %%", this.data.accuracyPercent() * count),
				GOOD_COLOR, alpha, "cherryprof.tip.accuracy");
		ratingBox(context, x + STAT_COLUMN_2_X, y + STAT_ROW_1_Y, alpha, mouseX, mouseY);
		statBox(context, x + STAT_COLUMN_3_X, y + STAT_ROW_1_Y, "cherryprof.profile.playtime",
				playtimeText(shownMinutes), accent(), alpha, "cherryprof.tip.playtime");

		statBox(context, x + CONTENT_LEFT, y + STAT_ROW_2_Y, "cherryprof.profile.damage",
				formatCount(Math.round(this.data.damage() * count)), TEXT_COLOR, alpha, "cherryprof.tip.damage");
		statBox(context, x + STAT_COLUMN_2_X, y + STAT_ROW_2_Y, "cherryprof.profile.bombsPlanted",
				formatCount(Math.round(this.data.bombPlants() * count)), TEXT_COLOR, alpha, "cherryprof.tip.bombsPlanted");
		statBox(context, x + STAT_COLUMN_3_X, y + STAT_ROW_2_Y, "cherryprof.profile.bombsDefused",
				formatCount(Math.round(this.data.bombDefuses() * count)), TEXT_COLOR, alpha, "cherryprof.tip.bombsDefused");

		statBox(context, x + CONTENT_LEFT, y + STAT_ROW_3_Y, "cherryprof.profile.shots",
				formatCount(Math.round(this.data.shots() * count)), TEXT_COLOR, alpha, "cherryprof.tip.shots");
		Long matches = ProfileStats.matches(this.requestedName);
		String matchesText = matches == null ? "—" : formatCount(Math.round(matches * count));
		statBox(context, x + STAT_COLUMN_2_X, y + STAT_ROW_3_Y, "cherryprof.profile.matches",
				matchesText, accent(), alpha, "cherryprof.tip.matches");
		statBox(context, x + STAT_COLUMN_3_X, y + STAT_ROW_3_Y, "cherryprof.profile.picks",
				formatCount(Math.round(this.data.pickups() * count)), TEXT_COLOR, alpha, "cherryprof.tip.picks");
	}

	/** Подсказка над рамкой статистики, если навести мышь. */
	private void renderTooltip(DrawContext context, int x, int y, float mouseX, float mouseY) {
		String tip = hoveredTip(x, y, mouseX, mouseY);
		if (tip == null) {
			return;
		}

		String text = "cherryprof.tip.rating".equals(tip) ? ratingTooltip() : Lang.get(tip);
		int width = scaledWidth(text, 1.0F) + 8;
		int tx = Math.round(mouseX) + 8;
		int ty = Math.round(mouseY) - 12;
		if (x + tx + width > PANEL_WIDTH) {
			tx = PANEL_WIDTH - width - 2;
		}
		context.fill(tx, ty, tx + width, ty + 13, bg(0xFF0A1015));
		border(context, tx, ty, width, 13, bg(borderColor()));
		text(context, text, tx + 4, ty + 3, 1.0F, TEXT_COLOR);
	}

	/** Ключ подсказки для рамки под мышкой или null. */
	private String hoveredTip(int x, int y, float mouseX, float mouseY) {
		if (!ProfileConfig.get().showStats()) {
			return null;
		}
		String[][] boxes = {
				{"cherryprof.tip.accuracy", "cherryprof.tip.rating", "cherryprof.tip.playtime"},
				{"cherryprof.tip.damage", "cherryprof.tip.bombsPlanted", "cherryprof.tip.bombsDefused"},
				{"cherryprof.tip.shots", "cherryprof.tip.matches", "cherryprof.tip.picks"}
		};
		int[] rows = {STAT_ROW_1_Y, STAT_ROW_2_Y, STAT_ROW_3_Y};
		int[] columns = {CONTENT_LEFT, STAT_COLUMN_2_X, STAT_COLUMN_3_X};

		for (int row = 0; row < rows.length; row++) {
			for (int column = 0; column < columns.length; column++) {
				if (inside(mouseX, mouseY, x + columns[column], y + rows[row], STAT_BOX_WIDTH, STAT_BOX_HEIGHT)) {
					return boxes[row][column];
				}
			}
		}
		return null;
	}

	/** Простая рамка в один пиксель. */
	private void border(DrawContext context, int x, int y, int width, int height, int color) {
		context.fill(x, y, x + width, y + 1, color);
		context.fill(x, y + height - 1, x + width, y + height, color);
		context.fill(x, y, x + 1, y + height, color);
		context.fill(x + width - 1, y, x + width, y + height, color);
	}

	/** Рамка с закруглёнными углами, как у карточек статистики. */
	private void frame(DrawContext context, int x, int y, int width, int height, float alpha) {
		int border = bg(withAlpha(boxBorder(), alpha));
		int background = bg(withAlpha(boxBg(), alpha));

		// Фон с вырезанными углами.
		context.fill(x + 2, y + 1, x + width - 2, y + height - 1, background);
		context.fill(x + 1, y + 2, x + width - 1, y + height - 2, background);

		// Стороны.
		context.fill(x + 2, y, x + width - 2, y + 1, border);
		context.fill(x + 2, y + height - 1, x + width - 2, y + height, border);
		context.fill(x, y + 2, x + 1, y + height - 2, border);
		context.fill(x + width - 1, y + 2, x + width, y + height - 2, border);

		// Углы.
		context.fill(x + 1, y + 1, x + 2, y + 2, border);
		context.fill(x + width - 2, y + 1, x + width - 1, y + 2, border);
		context.fill(x + 1, y + height - 2, x + 2, y + height - 1, border);
		context.fill(x + width - 2, y + height - 2, x + width - 1, y + height - 1, border);
	}

	private void statBox(DrawContext context, int x, int y, String labelKey, String value,
			int valueColor, float alpha, String tipKey) {
		frame(context, x, y, STAT_BOX_WIDTH, STAT_BOX_HEIGHT, alpha);
		text(context, fit(Lang.get(labelKey), STAT_BOX_WIDTH - 12, 1.0F), x + 6, y + 3, 1.0F, LABEL_COLOR, alpha);
		text(context, value, x + 6, y + 12, 1.5F, valueColor, alpha);
	}

	/** Рамка рейтинга: значок ранга слева от значения, если ранг известен. */
	private void ratingBox(DrawContext context, int x, int y, float alpha, float mouseX, float mouseY) {
		frame(context, x, y, STAT_BOX_WIDTH, STAT_BOX_HEIGHT, alpha);
		boolean hovered = this.state == State.READY
				&& ProfileStats.ratingFromServer(this.requestedName)
				&& inside(mouseX, mouseY, x, y, STAT_BOX_WIDTH, STAT_BOX_HEIGHT);
		if (hovered) {
			context.fill(x + 1, y + 1, x + STAT_BOX_WIDTH - 1, y + STAT_BOX_HEIGHT - 1,
					withAlpha(accent(), alpha * 0.16F));
		}
		text(context, fit(Lang.get("cherryprof.profile.mmr"), STAT_BOX_WIDTH - 12, 1.0F), x + 6, y + 3, 1.0F,
				LABEL_COLOR, alpha);

		String value = ProfileStats.displayRating(this.requestedName, this.data.mmr());
		int valueX = x + 6;
		int valueWidth = STAT_BOX_WIDTH - 12;
		// Значок всегда есть: если звания нет, рисуется тёмный значок no_rank.
		String rankName = ProfileStats.rank(this.requestedName);
		Identifier icon;
		if (rankName != null && !rankName.isBlank()) {
			icon = RankIcons.icon(rankName);
		} else {
			String iconName = RankIcons.NO_RANK;
			Long pts = ProfileStats.points(this.requestedName);
			if (pts != null) {
				RankLadder.Position pos = RankLadder.around(null, pts);
				if (pos != null && pos.icon() != null) {
					iconName = pos.icon();
				}
			}
			icon = RankIcons.iconFromName(iconName);
		}
		context.drawTexture(RenderPipelines.GUI_TEXTURED, icon, x + 6, y + 12, 0.0F, 0.0F,
				RANK_ICON_SIZE, RANK_ICON_SIZE, RANK_ICON_TEXTURE_SIZE, RANK_ICON_TEXTURE_SIZE,
				RANK_ICON_TEXTURE_SIZE, RANK_ICON_TEXTURE_SIZE, withAlpha(0xFFFFFFFF, alpha));
		valueX += RANK_ICON_SIZE + 3;
		valueWidth -= RANK_ICON_SIZE + 3;
		// "Калибровка 0/5" длинная — уменьшаем масштаб, чтобы влезло в рамку.
		float valueScale = value != null && value.length() > 8 ? 1.0F : 1.5F;
		text(context, fit(value, valueWidth, valueScale), valueX, y + 12, valueScale, accent(), alpha);

		// Шкала до следующего звания — тонкая полоса внизу рамки рейтинга.
		RankLadder.Progress progress = RankLadder.progress(ProfileStats.rank(this.requestedName),
				ProfileStats.points(this.requestedName));
		if (progress != null) {
			int barY = y + STAT_BOX_HEIGHT - 3;
			context.fill(x + 2, barY, x + STAT_BOX_WIDTH - 2, barY + 2, bg(withAlpha(trackColor(), alpha)));
			int filled = Math.round((STAT_BOX_WIDTH - 4) * progress.fraction());
			context.fill(x + 2, barY, x + 2 + filled, barY + 2, withAlpha(accent(), alpha));
		}

		if (hovered) {
			border(context, x, y, STAT_BOX_WIDTH, STAT_BOX_HEIGHT, withAlpha(accent(), alpha * 0.9F));
		}
	}

	/** До часа показываем минуты, после — часы с десятыми. */
	private static String playtimeText(long minutes) {
		if (minutes < 60) {
			return minutes + " мин";
		}
		return String.format(Locale.ROOT, "%.1f ч", minutes / 60.0);
	}

	/** Большие числа с пробелами между тысячами: 5 548 785. */
	private static String formatCount(long value) {
		return String.format(Locale.ROOT, "%,d", value).replace(',', ' ');
	}

	private void text(DrawContext context, String text, int x, int y, float scale, int color) {
		text(context, text, x, y, scale, color, this.windowAlpha);
	}

	private void text(DrawContext context, String text, int x, int y, float scale, int color, float alpha) {
		context.getMatrices().pushMatrix();
		context.getMatrices().translate(x, y);
		context.getMatrices().scale(scale, scale);
		context.drawTextWithShadow(this.textRenderer, text, 0, 0, withAlpha(color, alpha));
		context.getMatrices().popMatrix();
	}

	private void centeredText(DrawContext context, String text, int centerX, int y, float scale, int color) {
		centeredText(context, text, centerX, y, scale, color, this.windowAlpha);
	}

	private void centeredText(DrawContext context, String text, int centerX, int y, float scale, int color,
			float alpha) {
		text(context, text, centerX - scaledWidth(text, scale) / 2, y, scale, color, alpha);
	}

	private int scaledWidth(String text, float scale) {
		return Math.round(this.textRenderer.getWidth(text) * scale);
	}

	/** Обрезает текст, чтобы он влез в колонку. */
	private String fit(String text, int maxWidth, float scale) {
		TextRenderer renderer = this.textRenderer;
		if (renderer.getWidth(text) * scale <= maxWidth) {
			return text;
		}
		String ellipsis = "…";
		int limit = Math.round(maxWidth / scale) - renderer.getWidth(ellipsis);
		String cut = text;
		while (!cut.isEmpty() && renderer.getWidth(cut) > limit) {
			cut = cut.substring(0, cut.length() - 1);
		}
		return cut + ellipsis;
	}

	/** Прогресс досчёта цифр после загрузки данных. */
	private float countProgress(long now) {
		if (this.readyTimeMs < 0L) {
			return 0.0F;
		}
		return easeOutCubic(MathHelper.clamp(
				(now - this.readyTimeMs) / (float) COUNT_MS, 0.0F, 1.0F));
	}

	/** Появление отдельных строк с небольшой задержкой друг за другом. */
	private float contentAlpha(long now, int index) {
		if (this.readyTimeMs < 0L) {
			return 0.0F;
		}
		float progress = MathHelper.clamp(
				(now - this.readyTimeMs - index * STAGGER_MS) / (float) CONTENT_FADE_MS, 0.0F, 1.0F);
		return easeOutCubic(progress) * this.windowAlpha;
	}

	private static float easeOutCubic(float t) {
		float inverse = 1.0F - t;
		return 1.0F - inverse * inverse * inverse;
	}

	/** Цвет фона с учётом анимации и прозрачности из настроек. */
	private int bg(int color) {
		return withAlpha(color, this.windowAlpha * ProfileConfig.get().opacity());
	}

	private static int withAlpha(int color, float alpha) {
		int value = MathHelper.clamp((int) (((color >>> 24) & 0xFF) * alpha), 0, 255);
		return (value << 24) | (color & 0x00FFFFFF);
	}

	@Override
	public boolean mouseClicked(Click click, boolean doubled) {
		double mouseX = (click.x() - this.panelX) / this.panelScale;
		double mouseY = (click.y() - this.panelY) / this.panelScale;

		if (click.button() == 0) {
			if (inside(mouseX, mouseY, GEAR_OFFSET_X, GEAR_OFFSET_Y, GEAR_SIZE, GEAR_SIZE)) {
				playClick();
				CherryProfileClient.LOGGER.info(						"Профиль {}: открываю настройки", this.requestedName);
				this.client.setScreen(new ProfileSettingsScreen(this));
				return true;
			}

			if (inside(mouseX, mouseY, COPY_OFFSET_X, COPY_OFFSET_Y, COPY_SIZE, COPY_SIZE)) {
				copySummary();
				return true;
			}

			if (this.state == State.READY) {
				if (ProfileConfig.get().showStats()
						&& inside(mouseX, mouseY, STAT_COLUMN_2_X, STAT_ROW_1_Y, STAT_BOX_WIDTH, STAT_BOX_HEIGHT)) {
					openRatingStats();
					return true;
				}
				if (inside(mouseX, mouseY, COMPARE_X, COMPARE_Y, COMPARE_WIDTH, COMPARE_HEIGHT)) {
					openCompare();
					return true;
				}
				// Клик по нику копирует его в буфер обмена.
				if (this.data != null
						&& inside(mouseX, mouseY, 0, TOP_NAME_Y - 4, LEFT_WIDTH, BOTTOM_NAME_Y + 12 - (TOP_NAME_Y - 4))) {
					copyNickname();
					return true;
				}
			}

			if (this.state == State.ERROR
					&& inside(mouseX, mouseY, PANEL_WIDTH / 2 - RETRY_WIDTH / 2, 128, RETRY_WIDTH, RETRY_HEIGHT)) {
				playClick();
				CherryProfileClient.LOGGER.info("Профиль {}: повторная загрузка", this.requestedName);
				retry();
				return true;
			}
		}
		return super.mouseClicked(click, doubled);
	}

	/** Открывает экран статистики рейтинга (ранг, PO, последние матчи). */
	private void openRatingStats() {
		if (this.data == null) {
			return;
		}
		if (!ProfileStats.ratingFromServer(this.requestedName)) {
			CherryProfileClient.LOGGER.info(
					"Профиль {}: рейтинг берётся с сайта, окно PO не открывается", this.requestedName);
			return;
		}
		playClick();
		CherryProfileClient.LOGGER.info("Профиль {}: открываю статистику рейтинга", this.requestedName);
		MinecraftClient.getInstance().setScreen(new RatingStatsScreen(this, this.requestedName, this.data.mmr()));
	}

	/** Открывает сравнение с игроком, который смотрит профиль. */
	private void openCompare() {
		if (this.data == null) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		String own = client != null && client.player != null
				? client.player.getGameProfile().name() : null;
		if (own == null || own.isBlank()) {
			return;
		}
		playClick();
		CherryProfileClient.LOGGER.info("Профиль {}: открываю сравнение с {}", this.requestedName, own);
		MinecraftClient.getInstance().setScreen(new CompareScreen(this.requestedName, own));
	}

	/** Копирует ник игрока в буфер обмена и показывает подсказку. */
	private void copyNickname() {
		String nick = this.data.bottomName();
		if (nick == null || nick.isBlank()) {
			return;
		}
		playClick();
		MinecraftClient.getInstance().keyboard.setClipboard(nick);
		this.copiedNick = nick;
		this.copiedUntil = System.currentTimeMillis() + COPIED_HINT_MS;
		CherryProfileClient.LOGGER.info("Профиль {}: ник скопирован в буфер обмена", this.requestedName);
	}

	/** Подсказка блока рейтинга: источник, звание и сколько осталось до следующего звания. */
	private String ratingTooltip() {
		String text = ProfileStats.tooltip(this.requestedName);
		RankLadder.Progress progress = RankLadder.progress(ProfileStats.rank(this.requestedName),
				ProfileStats.points(this.requestedName));
		if (progress != null) {
			text = text + " · " + Lang.get("cherryprof.tip.progress", formatCount(progress.leftPoints()));
		}
		return text;
	}

	/** Когда профиль был обновлён: «обновлено 2 мин назад». */
	private void renderUpdated(DrawContext context, int x, int y, long now) {
		long at = ProfileCache.profileTime(this.requestedName);
		if (at <= 0L) {
			return;
		}
		long minutes = (now - at) / 60_000L;
		String line = minutes < 1L ? Lang.get("cherryprof.profile.updatedNow")
				: Lang.get("cherryprof.profile.updated", minutes);
		text(context, line, x + CONTENT_LEFT, y + 214, 1.0F, HINT_COLOR);
	}

	/** Кнопка «копировать строку профиля» рядом с шестерёнкой. */
	private void renderCopyButton(DrawContext context, int x, int y, int mouseX, int mouseY) {
		int bx = x + COPY_OFFSET_X;
		int by = y + COPY_OFFSET_Y;
		boolean hovered = mouseX >= COPY_OFFSET_X && mouseX < COPY_OFFSET_X + COPY_SIZE
				&& mouseY >= COPY_OFFSET_Y && mouseY < COPY_OFFSET_Y + COPY_SIZE;
		int background = withAlpha(fieldBg(), hovered ? 0.80F : 0.60F);
		context.fill(bx, by, bx + COPY_SIZE, by + COPY_SIZE, bg(background));
		border(context, bx, by, COPY_SIZE, COPY_SIZE,
				withAlpha(hovered ? accent() : borderColor(), this.windowAlpha));

		int icon = withAlpha(hovered ? accent() : 0xFFB9C6D2, this.windowAlpha);
		// Два листа друг за другом — значок «копировать».
		context.fill(bx + 4, by + 3, bx + 11, by + 4, icon);
		context.fill(bx + 4, by + 3, bx + 5, by + 10, icon);
		context.fill(bx + 4, by + 9, bx + 11, by + 10, icon);
		context.fill(bx + 10, by + 3, bx + 11, by + 10, icon);
		context.fill(bx + 6, by + 5, bx + 13, by + 6, icon);
		context.fill(bx + 12, by + 5, bx + 13, by + 12, icon);
		context.fill(bx + 6, by + 11, bx + 13, by + 12, icon);
	}

	/** Копирует готовую строку профиля в буфер обмена. */
	private void copySummary() {
		if (this.data == null) {
			return;
		}
		StringBuilder line = new StringBuilder(this.data.bottomName());
		line.append(" · K/D ").append(this.data.kdText());
		String rank = ProfileStats.rank(this.requestedName);
		if (rank != null && !rank.isBlank()) {
			line.append(" · ").append(rank);
		}
		line.append(" · ").append(ProfileStats.displayRating(this.requestedName, this.data.mmr())).append(" PO");
		Long matches = ProfileStats.matches(this.requestedName);
		if (matches != null) {
			line.append(" · ").append(Lang.get("cherryprof.profile.matches")).append(' ')
					.append(formatCount(matches));
		}
		playClick();
		MinecraftClient.getInstance().keyboard.setClipboard(line.toString());
		this.copiedNick = this.data.bottomName();
		this.copiedUntil = System.currentTimeMillis() + COPIED_HINT_MS;
		CherryProfileClient.LOGGER.info("Профиль {}: строка профиля скопирована", this.requestedName);
	}

	/** R или F5 — загрузить профиль заново, в обход памяти. */
	@Override
	public boolean keyPressed(KeyInput input) {
		if ((input.key() == GLFW.GLFW_KEY_R || input.key() == GLFW.GLFW_KEY_F5)
				&& this.state != State.LOADING) {
			CherryProfileClient.LOGGER.info("Профиль {}: обновление по клавише", this.requestedName);
			retry();
			return true;
		}
		return super.keyPressed(input);
	}

	/** Повторная загрузка в обход памяти. */
	private void retry() {
		this.data = null;
		this.extra = null;
		this.extraLoaded = false;
		this.avatarRequested = false;
		this.backgroundRequested = false;
		this.frameRequested = false;
		this.flagRequested = false;
		if (this.backgroundId != null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(this.backgroundId);
			this.backgroundId = null;
		}
		if (this.frameId != null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(this.frameId);
			this.frameId = null;
		}
		if (this.flagId != null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(this.flagId);
			this.flagId = null;
		}
		this.errorMessage = "";
		this.state = State.LOADING;
		this.readyTimeMs = -1L;
		this.startedLoading = true;
		startLoading(true);
	}

	private void playClick() {
		if (!ProfileConfig.get().sound()) {
			return;
		}
		MinecraftClient.getInstance().getSoundManager()
				.play(PositionedSoundInstance.ui(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F));
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int width, int height) {
		return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
	}

	@Override
	public void close() {
		CherryProfileClient.LOGGER.info("Профиль {}: окно закрыто", this.requestedName);
		ProfileStats.releaseScreen(this);
		if (this.avatarId != null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(this.avatarId);
			this.avatarId = null;
		}
		if (this.backgroundId != null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(this.backgroundId);
			this.backgroundId = null;
		}
		if (this.frameId != null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(this.frameId);
			this.frameId = null;
		}
		if (this.flagId != null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(this.flagId);
			this.flagId = null;
		}
		super.close();
	}
}
