package pizza.cherry.prof;

import java.util.Locale;

/**
 * Разбирает команду из клика по сообщению чата. Сервер вешает на ник игрока
 * команду открытия профиля ({@code /stats <ник>}, {@code /profile <ник>}
 * или {@code /player <ник>}).
 * Если в настройках выбран профиль мода, такая команда не уходит на сервер,
 * а открывает окно мода.
 */
public final class ChatProfileClick {
	private ChatProfileClick() {
	}

	/** Ник игрока из команды клика или {@code null}, если команда не про профиль. */
	public static String nicknameFromCommand(String command) {
		if (command == null) {
			return null;
		}
		String value = command.trim();
		while (value.startsWith("/")) {
			value = value.substring(1).trim();
		}
		if (value.isEmpty()) {
			return null;
		}

		String[] parts = value.split("\\s+");
		if (parts.length != 2) {
			return null;
		}
		String root = parts[0].toLowerCase(Locale.ROOT);
		if (!root.equals("stats") && !root.equals("profile") && !root.equals("player")) {
			return null;
		}
		return ProfileStats.normalize(parts[1]);
	}
}
