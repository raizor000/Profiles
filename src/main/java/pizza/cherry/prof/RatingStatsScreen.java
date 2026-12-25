package pizza.cherry.prof;

import java.util.List;
import java.util.Locale;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/**
 * Экран статистики рейтинга: текущее звание и PO, лестница соседних рангов
 * и последние матчи ranked competitive de.
 */
public class RatingStatsScreen extends Screen {
	private static final int PANEL_WIDTH = 520;
	private static final int PANEL_HEIGHT = 400;
	private static final int HEADER_HEIGHT = 28;
	private static final int PLATE_SIZE = 40;
	private static final int PLAYER_ICON_SIZE = 32;
	private static final int PLAYER_ICON_TEXTURE_SIZE = 16;
	private static final int PLATE_Y = 32;
	private static final int NEIGHBOR_ICON_SIZE = 22;
	private static final int NEIGHBOR_ICON_Y = 134;
	private static final int CARD_LOWER_X = 90;
	private static final int CARD_CURRENT_X = 260;
	private static final int CARD_HIGHER_X = 430;
	private static final int BAR_LEFT = 60;
	private static final int BAR_RIGHT = 460;
	private static final int BAR_Y = 113;
	private static final int BAR_HEIGHT = 8;
	private static final int STATS_TITLE_Y = 189;
	private static final int STATS_CELL_Y = 201;
	private static final int STATS_LEFT = 16;
	private static final int STATS_RIGHT = 504;
	private static final int STATS_CELL_WIDTH = 68;
	private static final int STATS_CELL_HEIGHT = 28;
	private static final int STATS_CELL_GAP = 2;
	private static final int DIVIDER_Y = 237;
	private static final int MATCHES_TITLE_Y = 244;
	private static final int MATCHES_HEADER_Y = 257;
	private static final int MATCHES_ROW_Y = 269;
	private static final int MATCHES_EMPTY_Y = 305;
	private static final int MATCHES_EMPTY_HINT_Y = 319;
	private static final int MATCHES_LEFT = 16;
	private static final int MATCHES_WIDTH = 488;
	private static final int MATCHES_RIGHT = 504;
	private static final int MATCH_ROW_HEIGHT = 17;
	private static final int MATCH_ROW_PITCH = 19;
	private static final int COL_RESULT = 22;
	private static final int COL_MAP = 92;
	private static final int COL_SCORE = 198;
	private static final int COL_KDA = 248;
	private static final int COL_DATE_RIGHT = 498;
	private static final int FOOTER_DIVIDER_Y = 371;
	private static final int FOOTER_Y = 381;
	private static final int TEXT_COLOR = 0xFFFFFFFF;
	private static final int LABEL_COLOR = 0xFF8C99A5;
	private static final int HINT_COLOR = 0xFF55606B;
	private static final int WARN_COLOR = 0xFFFF6B6B;
	private static final int WIN_COLOR = 0xFF5FD068;
	private static final int LOSS_COLOR = 0xFFE05C5C;
	private static final long WINDOW_FADE_MS = 380L;
	private static final long COUNT_MS = 850L;

	private final Screen parent;
	private final String nickname;
	private final long siteMmr;
	private long openTimeMs = System.currentTimeMillis();
	private float windowAlpha = 1.0F;
	private float panelX;
	private float panelY;
	private float panelScale = 1.0F;

	public RatingStatsScreen(Screen parent, String nickname, long siteMmr) {
		super(Text.literal(Lang.get("cherryprof.rating.title")));
		this.parent = parent;
		this.nickname = nickname;
		this.siteMmr = siteMmr;
	}

	@Override
	protected void init() {
		CherryProfileClient.LOGGER.info("Статистика рейтинга {}: окно создано", this.nickname);
		ProfileStats.request(this.nickname);
		RankedMatches.request(this.nickname, false);
		Cm2RankedStats.request(this.nickname, false);
	}

	/** Окно показано заново — проигрываем анимацию полосы и рейтинга с нуля. */
	@Override
	public void onDisplayed() {
		super.onDisplayed();
		this.openTimeMs = System.currentTimeMillis();
	}

	private float uiScale() {
		float fit = Math.min(1.0F, Math.min((this.height - 20) / (float) PANEL_HEIGHT,
				(this.width - 20) / (float) PANEL_WIDTH));
		return Math.max(0.4F, fit * ProfileConfig.get().uiScale());
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
		long now = System.currentTimeMillis();
		float fade = easeOutCubic(MathHelper.clamp((now - this.openTimeMs) / (float) WINDOW_FADE_MS, 0.0F, 1.0F));
		this.windowAlpha = fade;
		context.fill(0, 0, this.width, this.height, withAlpha(0x99000000, fade));

		float scale = this.uiScale();
		int slide = Math.round((1.0F - fade) * 10.0F);
		this.panelScale = scale;
		this.panelX = (this.width - PANEL_WIDTH * scale) / 2.0F;
		this.panelY = (this.height - PANEL_HEIGHT * scale) / 2.0F + slide;

		context.getMatrices().pushMatrix();
		context.getMatrices().translate(this.panelX, this.panelY);
		context.getMatrices().scale(scale, scale);
		this.renderCard(context, 0, 0);
		this.renderContent(context, 0, 0, now);
		context.getMatrices().popMatrix();
	}

	private void renderCard(DrawContext context, int x, int y) {
		context.fill(x + 2, y + 2, x + PANEL_WIDTH + 2, y + PANEL_HEIGHT + 2, bg(0x66000000));
		context.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, bg(ProfileConfig.get().shade(0.45F, 0.11F)));
		context.fill(x, y, x + PANEL_WIDTH, y + HEADER_HEIGHT, bg(ProfileConfig.get().shade(0.55F, 0.075F)));
		border(context, x, y, PANEL_WIDTH, PANEL_HEIGHT, bg(ProfileConfig.get().shade(0.35F, 0.18F)));
		text(context, Lang.get("cherryprof.rating.title"), x + 16, y + 11, 1.0F, LABEL_COLOR);
		String brand = Lang.get("cherryprof.profile.brand");
		text(context, brand, x + PANEL_WIDTH - 16 - scaledWidth(brand, 1.0F), y + 11, 1.0F, accent());
		context.fill(x + 16, y + HEADER_HEIGHT, x + PANEL_WIDTH - 16, y + HEADER_HEIGHT + 1,
				bg(ProfileConfig.get().shade(0.40F, 0.11F)));
	}

	private void renderContent(DrawContext context, int x, int y, long now) {
		long value = value();
		float count = countProgress(now);
		String rank = ProfileStats.rank(this.nickname);
		boolean calibration = ProfileStats.isCalibration(this.nickname);
		Long points = ProfileStats.points(this.nickname);
		RankLadder.Position position = calibration ? null : RankLadder.around(rank, points != null ? points : value);
		Identifier playerIcon = RankIcons.iconFromName(position != null ? position.icon() : RankIcons.iconName(rank));
		int plateX = x + CARD_CURRENT_X - PLATE_SIZE / 2;
		int plateY = y + PLATE_Y;
		frame(context, plateX, plateY, PLATE_SIZE, PLATE_SIZE, 1.0F);
		context.drawTexture(RenderPipelines.GUI_TEXTURED, playerIcon,
				x + CARD_CURRENT_X - PLAYER_ICON_SIZE / 2, plateY + 4, 0.0F, 0.0F,
				PLAYER_ICON_SIZE, PLAYER_ICON_SIZE, PLAYER_ICON_TEXTURE_SIZE, PLAYER_ICON_TEXTURE_SIZE,
				PLAYER_ICON_TEXTURE_SIZE, PLAYER_ICON_TEXTURE_SIZE, withAlpha(0xFFFFFFFF, this.windowAlpha));

		String valueText = calibration ? rank : (points != null ? ProfileStats.formatNumber(points) : ProfileStats.formatNumber(this.siteMmr)) + " PO";
		centeredText(context, fit(valueText, 420, 2.0F), x + CARD_CURRENT_X, y + 74, 2.0F, accent());
		String summary;
		if (calibration) {
			summary = Lang.get("cherryprof.rating.unavailable");
		} else if (position != null) {
			summary = stepName(position.current()) + " \u00b7 " + rangeText(position.current());
		} else if (rank != null && !rank.isBlank()) {
			summary = Lang.get("cherryprof.rating.currentRank", rank);
		} else {
			summary = Lang.get("cherryprof.rating.unavailable");
		}
		centeredText(context, fit(summary, 420, 1.0F), x + CARD_CURRENT_X, y + 95, 1.0F, LABEL_COLOR);
		if (position != null) {
			renderGauge(context, x, y, position, count);
		}
		renderRankedStats(context, x, y);

		context.fill(x + 16, y + DIVIDER_Y, x + PANEL_WIDTH - 16, y + DIVIDER_Y + 1,
				bg(ProfileConfig.get().shade(0.40F, 0.11F)));
		renderMatches(context, x, y);
		renderFooter(context, x, y);
	}

	/** Статистика игрока именно на рейтинге (PO): игра + cm2news — под званиями. */
	private void renderRankedStats(DrawContext context, int x, int y) {
		Cm2RankedStats.State state = Cm2RankedStats.get(this.nickname);
		Cm2RankedStats.Stats stats = state.stats();
		long scannedAt = state.status() == Cm2RankedStats.Status.READY ? state.updatedAt() : 0L;
		LocalMatchStats.Combined combined = LocalMatchStats.combined(this.nickname, stats, scannedAt);
		String title = Lang.get("cherryprof.rating.stats.title");
		text(context, fit(title, 300, 1.0F), x + STATS_LEFT, y + STATS_TITLE_Y, 1.0F, LABEL_COLOR);

		String caption;
		int captionColor;
		if (state.status() == Cm2RankedStats.Status.LOADING) {
			captionColor = accent();
			if (state.detailsTotal() > 0) {
				caption = Lang.get("cherryprof.rating.stats.timeProgress",
						state.detailsDone(), state.detailsTotal());
			} else if (state.pages() > 1) {
				caption = Lang.get("cherryprof.rating.stats.pages", state.pages());
			} else {
				caption = Lang.get("cherryprof.rating.stats.loading");
			}
		} else if (state.status() == Cm2RankedStats.Status.ERROR) {
			caption = Lang.get("cherryprof.rating.stats.error");
			captionColor = WARN_COLOR;
		} else {
			caption = "cm2news.xyz";
			captionColor = HINT_COLOR;
		}
		text(context, caption, x + STATS_RIGHT - scaledWidth(caption, 1.0F), y + STATS_TITLE_Y,
				1.0F, captionColor);

		boolean hasData = stats != null || combined.hasData();
		boolean pending = !hasData && (state.status() == Cm2RankedStats.Status.LOADING
				|| state.status() == Cm2RankedStats.Status.IDLE);
		String placeholder = pending ? "\u2026" : "\u2014";
		String[] labels = {
				Lang.get("cherryprof.rating.stats.kills"),
				Lang.get("cherryprof.rating.stats.deaths"),
				Lang.get("cherryprof.rating.stats.kd"),
				Lang.get("cherryprof.rating.stats.adr"),
				Lang.get("cherryprof.rating.stats.hs"),
				Lang.get("cherryprof.rating.stats.playtime"),
				Lang.get("cherryprof.rating.stats.matches")
		};
		String[] values = new String[labels.length];
		if (!hasData) {
			for (int i = 0; i < values.length; i++) {
				values[i] = placeholder;
			}
		} else {
			values[0] = ProfileStats.formatNumber(combined.kills());
			values[1] = ProfileStats.formatNumber(combined.deaths());
			values[2] = combined.matches() > 0L
					? String.format(Locale.ROOT, "%.2f", combined.kd()) : "\u2014";
			values[3] = combined.matches() > 0L && combined.rounds() > 0L
					? String.format(Locale.ROOT, "%.1f", combined.adr()) : "\u2014";
			values[4] = combined.hasHeadshot() ? combined.headshotPercent() + "%" : "\u2014";
			values[5] = combined.hasPlaytime() ? durationText(combined.playtimeSeconds()) : placeholder;
			values[6] = ProfileStats.formatNumber(combined.matches());
		}
		for (int i = 0; i < labels.length; i++) {
			int cellX = x + STATS_LEFT + i * (STATS_CELL_WIDTH + STATS_CELL_GAP);
			int cellY = y + STATS_CELL_Y;
			frame(context, cellX, cellY, STATS_CELL_WIDTH, STATS_CELL_HEIGHT, 1.0F);
			text(context, fit(labels[i], STATS_CELL_WIDTH - 12, 1.0F), cellX + 6, cellY + 3,
					1.0F, LABEL_COLOR);
			// K/D и ADR выделены акцентом, как урон в основном профиле.
			int valueColor = i == 2 || i == 3 ? accent() : TEXT_COLOR;
			text(context, fit(values[i], STATS_CELL_WIDTH - 12, 1.4F), cellX + 6, cellY + 12,
					1.4F, valueColor);
		}
	}

	/** Время на рейтинге: до часа минуты, дальше часы с десятыми. */
	private static String durationText(long seconds) {
		long minutes = Math.max(0L, Math.round(seconds / 60.0));
		if (minutes < 60L) {
			return minutes + " " + Lang.get("cherryprof.rating.stats.minutes");
		}
		return String.format(Locale.ROOT, "%.1f ", seconds / 3600.0)
				+ Lang.get("cherryprof.rating.stats.hours");
	}

	private void renderGauge(DrawContext context, int x, int y, RankLadder.Position position, float count) {
		int left = x + BAR_LEFT;
		int right = x + BAR_RIGHT;
		int barY = y + BAR_Y;
		int width = right - left;
		frame(context, left, barY, width, BAR_HEIGHT, 1.0F);
		int innerLeft = left + 2;
		int innerRight = right - 2;
		int innerY = barY + 2;
		int innerHeight = BAR_HEIGHT - 4;
		int innerWidth = innerRight - innerLeft;
		context.fill(innerLeft, innerY, innerRight, innerY + innerHeight, bg(trackColor()));
		// Полоса и бегунок плавно едут от нуля к текущему рейтингу.
		float fraction = position.fraction() * MathHelper.clamp(count, 0.0F, 1.0F);
		int markerX = innerLeft + Math.round(innerWidth * fraction);
		int filled = Math.max(0, Math.min(innerWidth, markerX - innerLeft));
		if (filled > 0) {
			context.fill(innerLeft, innerY, innerLeft + filled, innerY + innerHeight,
					withAlpha(accent(), this.windowAlpha * 0.42F));
		}

		context.fill(innerLeft, innerY, innerRight, innerY + 1, withAlpha(0x33FFFFFF, this.windowAlpha));
		context.fill(markerX - 2, barY - 4, markerX + 2, barY + BAR_HEIGHT + 4,
				withAlpha(0x99000000, this.windowAlpha));
		context.fill(markerX - 1, barY - 5, markerX + 1, barY + BAR_HEIGHT + 5,
				withAlpha(accent(), this.windowAlpha));
		context.fill(markerX - 4, barY - 1, markerX + 4, barY + BAR_HEIGHT + 1,
				withAlpha(0x99000000, this.windowAlpha));
		context.fill(markerX - 2, barY + 1, markerX + 2, barY + BAR_HEIGHT - 1,
				withAlpha(accent(), this.windowAlpha));
		renderRankCard(context, x, y + NEIGHBOR_ICON_Y, CARD_LOWER_X, position.lower(),
				position.lower() != null ? position.lower().icon() : null, false);
		renderRankCard(context, x, y + NEIGHBOR_ICON_Y, CARD_CURRENT_X, position.current(),
				position.icon(), true);
		renderRankCard(context, x, y + NEIGHBOR_ICON_Y, CARD_HIGHER_X, position.higher(),
				position.higher() != null ? position.higher().icon() : null, false);
	}

	private void renderRankCard(DrawContext context, int x, int iconY, int centerX,
			RankLadder.Step step, String iconName, boolean current) {
		Identifier icon = RankIcons.iconFromName(iconName != null ? iconName : RankIcons.NO_RANK);
		float iconAlpha = step != null ? 1.0F : 0.35F;
		context.drawTexture(RenderPipelines.GUI_TEXTURED, icon,
				x + centerX - NEIGHBOR_ICON_SIZE / 2, iconY, 0.0F, 0.0F,
				NEIGHBOR_ICON_SIZE, NEIGHBOR_ICON_SIZE, PLAYER_ICON_TEXTURE_SIZE, PLAYER_ICON_TEXTURE_SIZE,
				PLAYER_ICON_TEXTURE_SIZE, PLAYER_ICON_TEXTURE_SIZE,
				withAlpha(0xFFFFFFFF, this.windowAlpha * iconAlpha));
		String topLine;
		String bottomLine;
		if (step == null) {
			topLine = "\u2014";
			bottomLine = "\u2014";
		} else if (step.to() == null) {
			topLine = ProfileStats.formatNumber(step.from()) + "+";
			bottomLine = Lang.get("cherryprof.rating.unlimited");
		} else {
			topLine = step.tier() != null ? step.tier() : "";
			bottomLine = rangeText(step);
		}
		int topColor = current ? accent() : (step != null ? TEXT_COLOR : HINT_COLOR);
		int bottomColor = current ? accent() : (step != null ? LABEL_COLOR : HINT_COLOR);
		centeredText(context, topLine, x + centerX, iconY + 25, 1.0F, topColor);
		centeredText(context, bottomLine, x + centerX, iconY + 37, 1.0F, bottomColor);
	}

	private static String stepName(RankLadder.Step step) {
		String family = Lang.get("cherryprof.rating.rank." + step.family());
		return step.tier() != null ? family + " " + step.tier() : family;
	}

	private static String rangeText(RankLadder.Step step) {
		if (step.to() == null) {
			return ProfileStats.formatNumber(step.from()) + "+ PO";
		}
		return ProfileStats.formatNumber(step.from()) + "\u2013" + ProfileStats.formatNumber(step.to()) + " PO";
	}

	private void renderMatches(DrawContext context, int x, int y) {
		RankedMatches.State state = RankedMatches.get(this.nickname);
		int titleY = y + MATCHES_TITLE_Y;
		String title = Lang.get("cherryprof.rating.matches.title");
		text(context, fit(title, 330, 1.0F), x + MATCHES_LEFT, titleY, 1.0F, LABEL_COLOR);
		String status;
		int statusColor;
		if (state.status() == RankedMatches.Status.LOADING) {
			status = Lang.get(state.matches().isEmpty() ? "cherryprof.rating.matches.loading"
					: "cherryprof.rating.refreshing");
			statusColor = accent();
		} else if (state.status() == RankedMatches.Status.ERROR) {
			status = Lang.get("cherryprof.rating.matches.error");
			statusColor = WARN_COLOR;
		} else {
			status = "cm2news.xyz";
			statusColor = HINT_COLOR;
		}
		text(context, status, x + MATCHES_RIGHT - scaledWidth(status, 1.0F), titleY, 1.0F, statusColor);

		List<RankedMatches.Match> matches = state.matches();
		if (matches.isEmpty()) {
			String line;
			int color;
			if (state.status() == RankedMatches.Status.LOADING) {
				line = Lang.get("cherryprof.rating.matches.loading");
				color = HINT_COLOR;
			} else if (state.status() == RankedMatches.Status.ERROR) {
				line = Lang.get("cherryprof.rating.matches.error");
				color = WARN_COLOR;
			} else {
				line = Lang.get("cherryprof.rating.matches.empty");
				color = HINT_COLOR;
			}
			centeredText(context, line, x + PANEL_WIDTH / 2, y + MATCHES_EMPTY_Y, 1.0F, color);
			if (state.status() == RankedMatches.Status.ERROR) {
				centeredText(context, Lang.get("cherryprof.rating.refresh"), x + PANEL_WIDTH / 2,
						y + MATCHES_EMPTY_HINT_Y, 1.0F, HINT_COLOR);
			}
			return;
		}

		int headerY = y + MATCHES_HEADER_Y;
		text(context, Lang.get("cherryprof.rating.matches.result"), x + COL_RESULT, headerY, 1.0F, HINT_COLOR);
		text(context, Lang.get("cherryprof.rating.matches.map"), x + COL_MAP, headerY, 1.0F, HINT_COLOR);
		text(context, Lang.get("cherryprof.rating.matches.score"), x + COL_SCORE, headerY, 1.0F, HINT_COLOR);
		text(context, Lang.get("cherryprof.rating.matches.kda"), x + COL_KDA, headerY, 1.0F, HINT_COLOR);
		String dateHeader = Lang.get("cherryprof.rating.matches.date");
		text(context, dateHeader, x + COL_DATE_RIGHT - scaledWidth(dateHeader, 1.0F), headerY, 1.0F, HINT_COLOR);
		int rowY = y + MATCHES_ROW_Y;
		int count = Math.min(5, matches.size());
		for (int i = 0; i < count; i++) {
			RankedMatches.Match match = matches.get(i);
			frame(context, x + MATCHES_LEFT, rowY, MATCHES_WIDTH, MATCH_ROW_HEIGHT, 0.7F);
			int textY = rowY + 5;
			String resultText;
			int resultColor;
			if (!match.finished()) {
				resultText = Lang.get("cherryprof.rating.matches.live");
				resultColor = accent();
			} else if (Boolean.TRUE.equals(match.won())) {
				resultText = Lang.get("cherryprof.rating.matches.win");
				resultColor = WIN_COLOR;
			} else if (Boolean.FALSE.equals(match.won())) {
				resultText = Lang.get("cherryprof.rating.matches.loss");
				resultColor = LOSS_COLOR;
			} else if (match.hasResult() && match.scoreTeam1() != null
					&& match.scoreTeam1().equals(match.scoreTeam2())) {
				resultText = Lang.get("cherryprof.rating.matches.draw");
				resultColor = LABEL_COLOR;
			} else {
				resultText = "\u2014";
				resultColor = HINT_COLOR;
			}
			text(context, fit(resultText, 62, 1.0F), x + COL_RESULT, textY, 1.0F, resultColor);
			text(context, fit(match.map(), 100, 1.0F), x + COL_MAP, textY, 1.0F, TEXT_COLOR);
			String scoreText = match.hasResult() && match.scoreTeam1() != null && match.scoreTeam2() != null
					? match.scoreTeam1() + ":" + match.scoreTeam2() : "\u2014";
			text(context, scoreText, x + COL_SCORE, textY, 1.0F, TEXT_COLOR);
			String kdaText = match.kills() + "/" + match.deaths() + "/" + match.assists();
			text(context, kdaText, x + COL_KDA, textY, 1.0F, LABEL_COLOR);
			String dateText = match.date() != null && !match.date().isBlank() ? match.date() : "\u2014";
			text(context, dateText, x + COL_DATE_RIGHT - scaledWidth(dateText, 1.0F), textY, 1.0F, LABEL_COLOR);
			rowY += MATCH_ROW_PITCH;
		}
	}

	private void renderFooter(DrawContext context, int x, int y) {
		context.fill(x + 16, y + FOOTER_DIVIDER_Y, x + PANEL_WIDTH - 16, y + FOOTER_DIVIDER_Y + 1,
				bg(ProfileConfig.get().shade(0.40F, 0.11F)));
		String left = Lang.get("cherryprof.rating.refresh");
		text(context, left, x + 16, y + FOOTER_Y, 1.0F, HINT_COLOR);
		String right = Lang.get("cherryprof.common.back");
		text(context, right, x + PANEL_WIDTH - 16 - scaledWidth(right, 1.0F), y + FOOTER_Y, 1.0F, HINT_COLOR);
	}

	private long value() {
		Long points = ProfileStats.points(this.nickname);
		return points != null ? points : this.siteMmr;
	}

	private int accent() {
		return ProfileConfig.get().accent();
	}

	private int trackColor() {
		return ProfileConfig.get().shade(0.35F, 0.2F);
	}

	private int boxBg() {
		return ProfileConfig.get().shade(0.5F, 0.07F);
	}

	private int boxBorder() {
		return ProfileConfig.get().shade(0.3F, 0.2F);
	}

	private static void border(DrawContext context, int x, int y, int width, int height, int color) {
		context.fill(x, y, x + width, y + 1, color);
		context.fill(x, y + height - 1, x + width, y + height, color);
		context.fill(x, y, x + 1, y + height, color);
		context.fill(x + width - 1, y, x + width, y + height, color);
	}

	private void frame(DrawContext context, int x, int y, int width, int height, float alpha) {
		int border = bg(withAlpha(boxBorder(), alpha));
		int background = bg(withAlpha(boxBg(), alpha));
		context.fill(x + 2, y + 1, x + width - 2, y + height - 1, background);
		context.fill(x + 1, y + 2, x + width - 1, y + height - 2, background);
		context.fill(x + 2, y, x + width - 2, y + 1, border);
		context.fill(x + 2, y + height - 1, x + width - 2, y + height, border);
		context.fill(x, y + 2, x + 1, y + height - 2, border);
		context.fill(x + width - 1, y + 2, x + width, y + height - 2, border);
		context.fill(x + 1, y + 1, x + 2, y + 2, border);
		context.fill(x + width - 2, y + 1, x + width - 1, y + 2, border);
		context.fill(x + 1, y + height - 2, x + 2, y + height - 1, border);
		context.fill(x + width - 2, y + height - 2, x + width - 1, y + height - 1, border);
	}

	private void text(DrawContext context, String text, int x, int y, float scale, int color) {
		context.getMatrices().pushMatrix();
		context.getMatrices().translate(x, y);
		context.getMatrices().scale(scale, scale);
		context.drawTextWithShadow(this.textRenderer, text, 0, 0, withAlpha(color, this.windowAlpha));
		context.getMatrices().popMatrix();
	}

	private void centeredText(DrawContext context, String text, int centerX, int y, float scale, int color) {
		text(context, text, centerX - scaledWidth(text, scale) / 2, y, scale, color);
	}

	private int scaledWidth(String text, float scale) {
		return Math.round(this.textRenderer.getWidth(text) * scale);
	}

	private String fit(String text, int maxWidth, float scale) {
		TextRenderer renderer = this.textRenderer;
		if (renderer.getWidth(text) * scale <= maxWidth) {
			return text;
		}
		String ellipsis = "\u2026";
		int limit = Math.round(maxWidth / scale) - renderer.getWidth(ellipsis);
		String cut = text;
		while (!cut.isEmpty() && renderer.getWidth(cut) > limit) {
			cut = cut.substring(0, cut.length() - 1);
		}
		return cut + ellipsis;
	}

	/** Прогресс анимации полосы и рейтинга: от 0 до текущего значения. */
	private float countProgress(long now) {
		return easeOutCubic(MathHelper.clamp((now - this.openTimeMs) / (float) COUNT_MS, 0.0F, 1.0F));
	}

	private static float easeOutCubic(float t) {
		float inverse = 1.0F - t;
		return 1.0F - inverse * inverse * inverse;
	}

	private int bg(int color) {
		return withAlpha(color, this.windowAlpha * ProfileConfig.get().opacity());
	}

	private static int withAlpha(int color, float alpha) {
		int value = MathHelper.clamp((int) (((color >>> 24) & 0xFF) * alpha), 0, 255);
		return (value << 24) | (color & 0x00FFFFFF);
	}

	@Override
	public boolean keyPressed(KeyInput input) {
		if (input.key() == GLFW.GLFW_KEY_R || input.key() == GLFW.GLFW_KEY_F5) {
			playClick();
			CherryProfileClient.LOGGER.info("Статистика рейтинга {}: обновление", this.nickname);
			ProfileStats.request(this.nickname, true);
			RankedMatches.request(this.nickname, true);
			Cm2RankedStats.request(this.nickname, true);
			return true;
		}
		return super.keyPressed(input);
	}

	private void playClick() {
		if (ProfileConfig.get().sound()) {
			MinecraftClient.getInstance().getSoundManager()
					.play(PositionedSoundInstance.ui(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F));
		}
	}

	@Override
	public void close() {
		CherryProfileClient.LOGGER.info("Статистика рейтинга {}: окно закрыто", this.nickname);
		ProfileStats.releaseScreen(this);
		if (this.parent != null) {
			MinecraftClient.getInstance().setScreen(this.parent);
		} else {
			super.close();
		}
	}
}
