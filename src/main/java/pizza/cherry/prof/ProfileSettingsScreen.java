package pizza.cherry.prof;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * Окно настроек: цвет интерфейса ползунком оттенка, прозрачность, размер,
 * вид шкалы K/D и блоки окна. Всё применяется сразу и сохраняется на диск.
 */
public class ProfileSettingsScreen extends Screen {
	private static final int PANEL_WIDTH = 340;
	private static final int PANEL_HEIGHT = 412;
	private static final int PADDING = 16;
	private static final int HEADER_HEIGHT = 28;

	private static final int SLIDER_WIDTH = PANEL_WIDTH - PADDING * 2;
	private static final int SLIDER_HEIGHT = 14;

	private static final int HUE_Y = 50;
	private static final int OPACITY_Y = 100;
	private static final int SIZE_Y = 140;

	private static final int STYLE_Y = 180;
	private static final int STYLE_WIDTH = 148;
	private static final int STYLE_HEIGHT = 24;
	private static final int STYLE_GAP = 12;

	private static final int TOGGLE_Y = 226;
	private static final int TOGGLE_HEIGHT = 22;

	private static final int RATING_Y = 252;

	private static final int SOUND_Y = 284;

	private static final int CHAT_Y = 330;
	private static final int RESET_Y = 360;
	private static final int RESET_WIDTH = 148;
	private static final int RESET_HEIGHT = 22;

	private static final int TEXT_COLOR = 0xFFFFFFFF;
	private static final int LABEL_COLOR = 0xFF8C99A5;
	private static final int HINT_COLOR = 0xFF55606B;

	private enum Drag {
		NONE,
		HUE,
		OPACITY,
		SIZE
	}

	private final Screen parent;
	private Drag drag = Drag.NONE;

	private float panelX;
	private float panelY;
	private float panelScale = 1.0F;

	public ProfileSettingsScreen(Screen parent) {
		super(Text.literal(Lang.get("cherryprof.settings.title")));
		this.parent = parent;
	}

	/** Масштаб окна: на маленьком экране окно сжимается целиком. */
	private float uiScale() {
		float fit = Math.min(1.0F, Math.min((this.height - 20) / (float) PANEL_HEIGHT,
				(this.width - 20) / (float) PANEL_WIDTH));
		return Math.max(0.4F, fit);
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
		context.fill(0, 0, this.width, this.height, 0x99000000);

		float scale = uiScale();
		this.panelScale = scale;
		this.panelX = (this.width - PANEL_WIDTH * scale) / 2.0F;
		this.panelY = (this.height - PANEL_HEIGHT * scale) / 2.0F;

		context.getMatrices().pushMatrix();
		context.getMatrices().translate(this.panelX, this.panelY);
		context.getMatrices().scale(scale, scale);

		int x = 0;
		int y = 0;

		context.fill(x + 2, y + 2, x + PANEL_WIDTH + 2, y + PANEL_HEIGHT + 2, 0x66000000);
		context.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, panelBg());
		context.fill(x, y, x + PANEL_WIDTH, y + HEADER_HEIGHT, headerBg());
		border(context, x, y, PANEL_WIDTH, PANEL_HEIGHT, borderColor());

		text(context, Lang.get("cherryprof.settings.title"), x + PADDING, y + 11, 1.0F, LABEL_COLOR);
		String brand = Lang.get("cherryprof.profile.brand");
		text(context, brand, x + PANEL_WIDTH - PADDING - scaledWidth(brand, 1.0F), y + 11, 1.0F,
				ProfileConfig.get().accent());
		context.fill(x + PADDING, y + HEADER_HEIGHT, x + PANEL_WIDTH - PADDING, y + HEADER_HEIGHT + 1,
				dividerColor());

		renderHue(context, x, y);
		renderOpacity(context, x, y);
		renderSize(context, x, y);
		renderStyle(context, x, y);
		renderBlocks(context, x, y);
		renderChat(context, x, y);
		renderReset(context, x, y);

		String hint = Lang.get("cherryprof.common.back");
		text(context, hint, x + PANEL_WIDTH - PADDING - scaledWidth(hint, 1.0F), y + PANEL_HEIGHT - 18, 1.0F,
				HINT_COLOR);

		context.getMatrices().popMatrix();
	}

	private void renderHue(DrawContext context, int x, int y) {
		ProfileConfig config = ProfileConfig.get();
		text(context, Lang.get("cherryprof.settings.color"), x + PADDING, y + 38, 1.0F, LABEL_COLOR);

		int sliderX = x + PADDING;
		int sliderY = y + HUE_Y;

		// Градиент всех оттенков — по две колонки на шаг.
		for (int i = 0; i < SLIDER_WIDTH; i += 2) {
			int hue = Math.round(i / (float) (SLIDER_WIDTH - 1) * 359.0F);
			context.fill(sliderX + i, sliderY, Math.min(sliderX + i + 2, sliderX + SLIDER_WIDTH),
					sliderY + SLIDER_HEIGHT, ProfileConfig.colorForHue(hue));
		}
		border(context, sliderX, sliderY, SLIDER_WIDTH, SLIDER_HEIGHT, dividerColor());
		handle(context, sliderX, sliderY, config.hue() / 359.0F);

		int infoY = y + HUE_Y + SLIDER_HEIGHT + 6;
		context.fill(x + PADDING, infoY, x + PADDING + 10, infoY + 10, config.accent());
		border(context, x + PADDING, infoY, 10, 10, dividerColor());
		text(context, String.format("#%06X", config.accent() & 0xFFFFFF), x + PADDING + 14, infoY + 1, 1.0F,
				TEXT_COLOR);

		String hue = Lang.get("cherryprof.settings.hue", config.hue());
		text(context, hue, x + PANEL_WIDTH - PADDING - scaledWidth(hue, 1.0F), infoY + 1, 1.0F, HINT_COLOR);
	}

	private void renderOpacity(DrawContext context, int x, int y) {
		ProfileConfig config = ProfileConfig.get();
		float fraction = (config.opacity() - 0.35F) / (1.0F - 0.35F);

		text(context, Lang.get("cherryprof.settings.opacity"), x + PADDING, y + 88, 1.0F, LABEL_COLOR);
		int sliderY = y + OPACITY_Y;
		context.fill(x + PADDING, sliderY, x + PADDING + SLIDER_WIDTH, sliderY + SLIDER_HEIGHT, fieldBg());
		context.fill(x + PADDING, sliderY, x + PADDING + Math.round(SLIDER_WIDTH * fraction),
				sliderY + SLIDER_HEIGHT, config.accent());
		border(context, x + PADDING, sliderY, SLIDER_WIDTH, SLIDER_HEIGHT, dividerColor());
		handle(context, x + PADDING, sliderY, fraction);

		String value = Math.round(config.opacity() * 100.0F) + " %";
		text(context, value, x + PANEL_WIDTH - PADDING - scaledWidth(value, 1.0F), y + 88, 1.0F, TEXT_COLOR);
	}

	private void renderSize(DrawContext context, int x, int y) {
		ProfileConfig config = ProfileConfig.get();
		float fraction = (config.uiScale() - 0.75F) / (1.25F - 0.75F);

		text(context, Lang.get("cherryprof.settings.size"), x + PADDING, y + 128, 1.0F, LABEL_COLOR);
		int sliderY = y + SIZE_Y;
		context.fill(x + PADDING, sliderY, x + PADDING + SLIDER_WIDTH, sliderY + SLIDER_HEIGHT, fieldBg());
		context.fill(x + PADDING, sliderY, x + PADDING + Math.round(SLIDER_WIDTH * fraction),
				sliderY + SLIDER_HEIGHT, config.accent());
		border(context, x + PADDING, sliderY, SLIDER_WIDTH, SLIDER_HEIGHT, dividerColor());
		handle(context, x + PADDING, sliderY, fraction);

		String value = Math.round(config.uiScale() * 100.0F) + " %";
		text(context, value, x + PANEL_WIDTH - PADDING - scaledWidth(value, 1.0F), y + 128, 1.0F, TEXT_COLOR);
	}

	private void renderStyle(DrawContext context, int x, int y) {
		text(context, Lang.get("cherryprof.settings.kd"), x + PADDING, y + 168, 1.0F, LABEL_COLOR);
		styleButton(context, x + PADDING, y + STYLE_Y, Lang.get("cherryprof.settings.arc"),
				ProfileConfig.KdStyle.ARC);
		styleButton(context, x + PADDING + STYLE_WIDTH + STYLE_GAP, y + STYLE_Y,
				Lang.get("cherryprof.settings.bar"), ProfileConfig.KdStyle.BAR);
	}

	private void renderBlocks(DrawContext context, int x, int y) {
		ProfileConfig config = ProfileConfig.get();
		text(context, Lang.get("cherryprof.settings.blocks"), x + PADDING, y + 214, 1.0F, LABEL_COLOR);
		toggleButton(context, x + PADDING, y + TOGGLE_Y, STYLE_WIDTH, Lang.get("cherryprof.settings.clan"),
				config.showClan());
		toggleButton(context, x + PADDING + STYLE_WIDTH + STYLE_GAP, y + TOGGLE_Y, STYLE_WIDTH,
				Lang.get("cherryprof.settings.stats"), config.showStats());
		toggleButton(context, x + PADDING, y + RATING_Y, SLIDER_WIDTH,
				Lang.get(config.serverRating() ? "cherryprof.settings.rating.server"
						: "cherryprof.settings.rating.site"),
				config.serverRating());
		toggleButton(context, x + PADDING, y + SOUND_Y, SLIDER_WIDTH,
				Lang.get("cherryprof.settings.sound"), config.sound());
	}

	private void renderChat(DrawContext context, int x, int y) {
		text(context, Lang.get("cherryprof.settings.chat"), x + PADDING, y + CHAT_Y - 12, 1.0F, LABEL_COLOR);
		chatButton(context, x + PADDING, y + CHAT_Y, Lang.get("cherryprof.settings.chat.server"),
				ProfileConfig.ChatProfile.SERVER);
		chatButton(context, x + PADDING + STYLE_WIDTH + STYLE_GAP, y + CHAT_Y,
				Lang.get("cherryprof.settings.chat.mod"), ProfileConfig.ChatProfile.MOD);
	}

	private void renderReset(DrawContext context, int x, int y) {
		int bx = x + PANEL_WIDTH - PADDING - RESET_WIDTH;
		int by = y + RESET_Y;
		context.fill(bx, by, bx + RESET_WIDTH, by + RESET_HEIGHT, buttonBg());
		border(context, bx, by, RESET_WIDTH, RESET_HEIGHT, borderColor());
		String label = Lang.get("cherryprof.settings.reset");
		text(context, label, bx + (RESET_WIDTH - scaledWidth(label, 1.0F)) / 2, by + 7, 1.0F, TEXT_COLOR);
	}

	private void styleButton(DrawContext context, int x, int y, String label, ProfileConfig.KdStyle style) {
		boolean selected = ProfileConfig.get().kdStyle() == style;
		int accent = ProfileConfig.get().accent();

		context.fill(x, y, x + STYLE_WIDTH, y + STYLE_HEIGHT,
				selected ? (accent & 0x00FFFFFF) | 0x33000000 : buttonBg());
		border(context, x, y, STYLE_WIDTH, STYLE_HEIGHT, selected ? accent : borderColor());

		int textColor = selected ? accent : TEXT_COLOR;
		text(context, label, x + (STYLE_WIDTH - scaledWidth(label, 1.0F)) / 2, y + 8, 1.0F, textColor);
	}

	private void chatButton(DrawContext context, int x, int y, String label, ProfileConfig.ChatProfile mode) {
		boolean selected = ProfileConfig.get().chatProfile() == mode;
		int accent = ProfileConfig.get().accent();

		context.fill(x, y, x + STYLE_WIDTH, y + STYLE_HEIGHT,
				selected ? (accent & 0x00FFFFFF) | 0x33000000 : buttonBg());
		border(context, x, y, STYLE_WIDTH, STYLE_HEIGHT, selected ? accent : borderColor());

		int textColor = selected ? accent : TEXT_COLOR;
		text(context, label, x + (STYLE_WIDTH - scaledWidth(label, 1.0F)) / 2, y + 8, 1.0F, textColor);
	}

	private void toggleButton(DrawContext context, int x, int y, int width, String label, boolean on) {
		int accent = ProfileConfig.get().accent();
		context.fill(x, y, x + width, y + TOGGLE_HEIGHT, on ? (accent & 0x00FFFFFF) | 0x33000000 : buttonBg());
		border(context, x, y, width, TOGGLE_HEIGHT, on ? accent : borderColor());

		int textColor = on ? accent : LABEL_COLOR;
		text(context, label, x + (width - scaledWidth(label, 1.0F)) / 2, y + 7, 1.0F, textColor);
	}

	private void handle(DrawContext context, int sliderX, int sliderY, float fraction) {
		int handleX = Math.round(sliderX + fraction * (SLIDER_WIDTH - 1));
		context.fill(handleX - 2, sliderY - 3, handleX + 2, sliderY + SLIDER_HEIGHT + 3, 0xFFFFFFFF);
		context.fill(handleX - 1, sliderY - 2, handleX + 1, sliderY + SLIDER_HEIGHT + 2, headerBg());
	}

	private void border(DrawContext context, int x, int y, int width, int height, int color) {
		context.fill(x, y, x + width, y + 1, color);
		context.fill(x, y + height - 1, x + width, y + height, color);
		context.fill(x, y, x + 1, y + height, color);
		context.fill(x + width - 1, y, x + width, y + height, color);
	}

	private void text(DrawContext context, String text, int x, int y, float scale, int color) {
		context.getMatrices().pushMatrix();
		context.getMatrices().translate(x, y);
		context.getMatrices().scale(scale, scale);
		context.drawTextWithShadow(this.textRenderer, text, 0, 0, color);
		context.getMatrices().popMatrix();
	}

	private int scaledWidth(String text, float scale) {
		TextRenderer renderer = this.textRenderer;
		return Math.round(renderer.getWidth(text) * scale);
	}

	/** Фон окна настроек — тёмный вариант выбранного оттенка. */
	private int panelBg() {
		return ProfileConfig.get().shade(0.45F, 0.11F);
	}

	/** Верхняя полоса окна настроек. */
	private int headerBg() {
		return ProfileConfig.get().shade(0.55F, 0.075F);
	}

	/** Рамка окна настроек. */
	private int borderColor() {
		return ProfileConfig.get().shade(0.35F, 0.18F);
	}

	/** Разделители окна настроек. */
	private int dividerColor() {
		return ProfileConfig.get().shade(0.40F, 0.11F);
	}

	/** Фон невыбранной кнопки. */
	private int buttonBg() {
		return ProfileConfig.get().shade(0.45F, 0.13F);
	}

	/** Фон дорожки ползунка. */
	private int fieldBg() {
		return ProfileConfig.get().shade(0.40F, 0.16F);
	}

	@Override
	public boolean mouseClicked(Click click, boolean doubled) {
		double mouseX = (click.x() - this.panelX) / this.panelScale;
		double mouseY = (click.y() - this.panelY) / this.panelScale;

		if (click.button() != 0) {
			return super.mouseClicked(click, doubled);
		}

		if (inside(mouseX, mouseY, PADDING, HUE_Y - 4, SLIDER_WIDTH, SLIDER_HEIGHT + 8)) {
			this.drag = Drag.HUE;
			applyDrag(mouseX);
			return true;
		}
		if (inside(mouseX, mouseY, PADDING, OPACITY_Y - 4, SLIDER_WIDTH, SLIDER_HEIGHT + 8)) {
			this.drag = Drag.OPACITY;
			applyDrag(mouseX);
			return true;
		}
		if (inside(mouseX, mouseY, PADDING, SIZE_Y - 4, SLIDER_WIDTH, SLIDER_HEIGHT + 8)) {
			this.drag = Drag.SIZE;
			applyDrag(mouseX);
			return true;
		}

		if (inside(mouseX, mouseY, PADDING, STYLE_Y, STYLE_WIDTH, STYLE_HEIGHT)) {
			playClick();
			chooseStyle(ProfileConfig.KdStyle.ARC);
			return true;
		}
		if (inside(mouseX, mouseY, PADDING + STYLE_WIDTH + STYLE_GAP, STYLE_Y, STYLE_WIDTH, STYLE_HEIGHT)) {
			playClick();
			chooseStyle(ProfileConfig.KdStyle.BAR);
			return true;
		}

		if (inside(mouseX, mouseY, PADDING, TOGGLE_Y, STYLE_WIDTH, TOGGLE_HEIGHT)) {
			playClick();
			toggleClan();
			return true;
		}
		if (inside(mouseX, mouseY, PADDING + STYLE_WIDTH + STYLE_GAP, TOGGLE_Y, STYLE_WIDTH, TOGGLE_HEIGHT)) {
			playClick();
			toggleStats();
			return true;
		}
		if (inside(mouseX, mouseY, PADDING, RATING_Y, SLIDER_WIDTH, TOGGLE_HEIGHT)) {
			playClick();
			toggleServerRating();
			return true;
		}

		if (inside(mouseX, mouseY, PADDING, SOUND_Y, SLIDER_WIDTH, TOGGLE_HEIGHT)) {
			playClick();
			toggleSound();
			return true;
		}

		if (inside(mouseX, mouseY, PADDING, CHAT_Y, STYLE_WIDTH, STYLE_HEIGHT)) {
			playClick();
			chooseChatProfile(ProfileConfig.ChatProfile.SERVER);
			return true;
		}
		if (inside(mouseX, mouseY, PADDING + STYLE_WIDTH + STYLE_GAP, CHAT_Y, STYLE_WIDTH, STYLE_HEIGHT)) {
			playClick();
			chooseChatProfile(ProfileConfig.ChatProfile.MOD);
			return true;
		}

		if (inside(mouseX, mouseY, PANEL_WIDTH - PADDING - RESET_WIDTH, RESET_Y, RESET_WIDTH, RESET_HEIGHT)) {
			playClick();
			reset();
			return true;
		}

		return super.mouseClicked(click, doubled);
	}

	@Override
	public boolean mouseDragged(Click click, double offsetX, double offsetY) {
		if (this.drag != Drag.NONE) {
			applyDrag((click.x() - this.panelX) / this.panelScale);
			return true;
		}
		return super.mouseDragged(click, offsetX, offsetY);
	}

	@Override
	public boolean mouseReleased(Click click) {
		if (this.drag != Drag.NONE) {
			this.drag = Drag.NONE;
			ProfileConfig.get().save();
			return true;
		}
		return super.mouseReleased(click);
	}

	/** Двигает выбранный ползунок по положению мыши. */
	private void applyDrag(double mouseX) {
		float fraction = MathHelper.clamp((float) ((mouseX - PADDING) / (SLIDER_WIDTH - 1)), 0.0F, 1.0F);
		ProfileConfig config = ProfileConfig.get();

		switch (this.drag) {
			case HUE -> config.hue(Math.round(fraction * 359.0F));
			case OPACITY -> config.opacity(0.35F + fraction * (1.0F - 0.35F));
			case SIZE -> config.uiScale(0.75F + fraction * (1.25F - 0.75F));
			default -> {
			}
		}
	}

	private void chooseStyle(ProfileConfig.KdStyle style) {
		ProfileConfig config = ProfileConfig.get();
		config.kdStyle(style);
		config.save();
		CherryProfileClient.LOGGER.info("Профиль: шкала K/D — {}", style);
	}

	private void toggleClan() {
		ProfileConfig config = ProfileConfig.get();
		config.showClan(!config.showClan());
		config.save();
	}

	private void toggleStats() {
		ProfileConfig config = ProfileConfig.get();
		config.showStats(!config.showStats());
		config.save();
	}

	private void toggleServerRating() {
		ProfileConfig config = ProfileConfig.get();
		config.serverRating(!config.serverRating());
		config.save();
		CherryProfileClient.LOGGER.info("Профиль: рейтинг — {}",
				config.serverRating() ? "с сервера (/stats)" : "с сайта");
	}

	private void toggleSound() {
		ProfileConfig config = ProfileConfig.get();
		config.sound(!config.sound());
		config.save();
		CherryProfileClient.LOGGER.info("Профиль: звук кнопок — {}", config.sound() ? "вкл" : "выкл");
	}

	private void chooseChatProfile(ProfileConfig.ChatProfile mode) {
		ProfileConfig config = ProfileConfig.get();
		config.chatProfile(mode);
		config.save();
		CherryProfileClient.LOGGER.info("Профиль: открытие профиля по клику в чате — {}",
				mode == ProfileConfig.ChatProfile.MOD ? "от мода" : "от сервера");
	}

	private void reset() {
		ProfileConfig config = ProfileConfig.get();
		config.reset();
		config.save();
		CherryProfileClient.LOGGER.info("Профиль: настройки сброшены");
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
		ProfileStats.releaseScreen(this);
		this.client.setScreen(this.parent);
		ProfileStats.rememberScreen(this.parent);
	}
}
