package pizza.cherry.prof;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;

/**
 * Один профиль с cherry.pizza.
 *
 * @param nickname        никнейм аккаунта в нижнем регистре (как хранит сайт)
 * @param displayName     отображаемый никнейм ("верхний"), может быть null
 * @param accountType     тип аккаунта с сайта: DEFAULT, MODERATOR или ADMIN
 * @param mmr             MMR — рейтинг игрока с сайта
 * @param kills           статистика "kill"
 * @param deaths          статистика "death"
 * @param shots           статистика "shoot"
 * @param damage          статистика "given_damage" — нанесённый урон
 * @param bombPlants      статистика "bomb_plant" — поставленные бомбы
 * @param bombDefuses     статистика "bomb_defuse" — разминированные бомбы
 * @param receivedDamage  статистика "received_damage" — полученный урон
 * @param pickups         статистика "pickup_item" — поднятые предметы
 * @param playtimeMinutes статистика "playtime" — сайт отдаёт минуты
 * @param registeredAt    дата регистрации
 * @param mailSha256      SHA-256 почты аккаунта, из него сайт делает ссылку на аватар
 */
public record ProfileData(
		String accountId,
		String nickname,
		String displayName,
		String accountType,
		long mmr,
		boolean prime,
		long kills,
		long deaths,
		long shots,
		long damage,
		long bombPlants,
		long bombDefuses,
		long receivedDamage,
		long pickups,
		long playtimeMinutes,
		Instant registeredAt,
		String mailSha256
) {
	/** Ники разработчиков мода: у них особая плашка вместо PRIME, MODERATOR и т.д. */
	private static final Set<String> DEVELOPERS = Set.of("denkagrief", "mokingbird");

	/** Ссылка на аватар ровно такая, какую строит сам сайт (Gravatar). */
	public String avatarUrl() {
		if (mailSha256 == null || mailSha256.isBlank()) {
			return null;
		}
		return "https://gravatar.com/avatar/" + mailSha256 + "?size=256&d=identicon";
	}

	private static final DateTimeFormatter DATE_FORMAT =
			DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT).withZone(ZoneId.systemDefault());

	/** "Верхний" никнейм — то, что сайт показывает над профилем. */
	public String topName() {
		return displayName == null || displayName.isBlank() ? nickname : displayName;
	}

	/**
	 * Текст плашки под фото. У разработчиков мода — DEVELOPER, у остальных
	 * сайт показывает плашку только у prime-аккаунтов: у модераторов и админов
	 * вместо PRIME выводится тип аккаунта.
	 */
	public String badgeText() {
		if (isDeveloper()) {
			return "MOD_DEVELOPER";
		}
		if (!prime) {
			return null;
		}
		if (accountType != null && !accountType.isBlank()
				&& !"DEFAULT".equalsIgnoreCase(accountType)) {
			return accountType.toUpperCase(Locale.ROOT);
		}
		return "PRIME";
	}

	/** Разработчик ли это мода (denkagrief или mokingbird). */
	public boolean isDeveloper() {
		return nickname != null && DEVELOPERS.contains(nickname.toLowerCase(Locale.ROOT));
	}

	/** "Нижний" никнейм — логин аккаунта. */
	public String bottomName() {
		return nickname;
	}

	public double kd() {
		if (deaths <= 0) {
			return kills;
		}
		return (double) kills / (double) deaths;
	}

	public String kdText() {
		return String.format(Locale.ROOT, "%.2f", kd());
	}

	/** Минуты с сайта переводятся в часы. */
	public double playtimeHours() {
		return playtimeMinutes / 60.0;
	}

	public String playtimeHoursText() {
		return String.format(Locale.ROOT, "%.1f ч", playtimeHours());
	}

	/** Доля полученного урона от нанесённого — для сравнения двух игроков. */
	public double damageRatio() {
		return damage <= 0 ? 0.0 : (double) damage / (double) Math.max(1L, receivedDamage);
	}

	/** Доля убийств от выстрелов — единственная «точность», которую отдаёт сайт. */
	public double accuracyPercent() {
		return shots <= 0 ? 0.0 : (double) kills / (double) shots * 100.0;
	}

	public String registeredDateText() {
		return registeredAt == null ? "—" : DATE_FORMAT.format(registeredAt);
	}
}
