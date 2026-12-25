package pizza.cherry.prof;

import java.util.Arrays;

/**
 * Растеризует дугу K/D с суперсэмплингом: каждый пиксель покрывается сеткой
 * 8×8 подпикселей, поэтому края дуги и граница зелёной/красной частей
 * получаются плавными, без «лесенки». Результат — массив ARGB-пикселей.
 */
final class ArcRasterizer {
	private static final int SUBSAMPLES = 8;
	private static final int SAMPLES_PER_PIXEL = SUBSAMPLES * SUBSAMPLES;

	private final int width;
	private final int height;
	/** Для каждого пикселя — начало его углов в массиве {@link #angles}. */
	private final int[] starts;
	/** Углы подпикселей дуги: 0° — слева, 90° — сверху, 180° — справа. */
	private final float[] angles;

	ArcRasterizer(int radius, int thickness, int margin) {
		this.width = radius * 2 + margin * 2;
		this.height = radius + margin * 2;
		float centerX = this.width / 2.0F;
		float centerY = this.height - margin;
		float outerSquared = (float) radius * radius;
		float innerRadius = Math.max(0, radius - thickness);
		float innerSquared = innerRadius * innerRadius;
		int pixelCount = this.width * this.height;

		this.starts = new int[pixelCount + 1];
		float[] found = new float[pixelCount * SAMPLES_PER_PIXEL];
		int count = 0;
		for (int py = 0; py < this.height; py++) {
			for (int px = 0; px < this.width; px++) {
				this.starts[py * this.width + px] = count;
				for (int sy = 0; sy < SUBSAMPLES; sy++) {
					for (int sx = 0; sx < SUBSAMPLES; sx++) {
						float x = px + (sx + 0.5F) / SUBSAMPLES - centerX;
						float y = py + (sy + 0.5F) / SUBSAMPLES - centerY;
						if (y > 0.0F) {
							continue;
						}
						float distanceSquared = x * x + y * y;
						if (distanceSquared > outerSquared || distanceSquared < innerSquared) {
							continue;
						}
						found[count++] = (float) Math.toDegrees(Math.atan2(-y, -x));
					}
				}
			}
		}
		this.starts[pixelCount] = count;
		this.angles = Arrays.copyOf(found, count);
	}

	int width() {
		return this.width;
	}

	int height() {
		return this.height;
	}

	/**
	 * Заполняет {@code out} пикселями дуги.
	 *
	 * @param count      прогресс заполнения 0..1
	 * @param boundary   граница убийств/смертей в градусах 0..180
	 * @param trackColor цвет дорожки дуги
	 * @param goodColor  цвет убийств (слева)
	 * @param warnColor  цвет смертей (справа)
	 * @param alpha      общая прозрачность 0..1
	 */
	void render(float count, float boundary, int trackColor, int goodColor, int warnColor, float alpha, int[] out) {
		int clampedCount = Math.max(0, Math.min(255, Math.round(alpha * 255.0F)));
		if (clampedCount <= 0) {
			Arrays.fill(out, 0, this.width * this.height, 0);
			return;
		}
		float goodEnd = boundary * Math.max(0.0F, Math.min(1.0F, count));
		float warnStart = 180.0F - (180.0F - boundary) * Math.max(0.0F, Math.min(1.0F, count));
		int trackR = (trackColor >> 16) & 0xFF;
		int trackG = (trackColor >> 8) & 0xFF;
		int trackB = trackColor & 0xFF;
		int goodR = (goodColor >> 16) & 0xFF;
		int goodG = (goodColor >> 8) & 0xFF;
		int goodB = goodColor & 0xFF;
		int warnR = (warnColor >> 16) & 0xFF;
		int warnG = (warnColor >> 8) & 0xFF;
		int warnB = warnColor & 0xFF;

		for (int pixel = 0; pixel < this.width * this.height; pixel++) {
			int from = this.starts[pixel];
			int to = this.starts[pixel + 1];
			if (from == to) {
				out[pixel] = 0;
				continue;
			}
			int good = 0;
			int warn = 0;
			int track = 0;
			for (int i = from; i < to; i++) {
				float angle = this.angles[i];
				if (angle <= goodEnd) {
					good++;
				} else if (angle >= warnStart) {
					warn++;
				} else {
					track++;
				}
			}
			int samples = good + warn + track;
			int r = (good * goodR + warn * warnR + track * trackR + samples / 2) / samples;
			int g = (good * goodG + warn * warnG + track * trackG + samples / 2) / samples;
			int b = (good * goodB + warn * warnB + track * trackB + samples / 2) / samples;
			int a = Math.round(clampedCount * samples / (float) SAMPLES_PER_PIXEL);
			out[pixel] = (Math.min(255, a) << 24) | (r << 16) | (g << 8) | b;
		}
	}
}
