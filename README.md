# Profiles

Клиентский мод для Minecraft **1.21.11 (Fabric)**, который открывает профили
игроков с [cherry.pizza](https://cherry.pizza) прямо в игре. Команда
`/profile <nickname>` (или короткая `/p <nickname>`) показывает карточку
игрока; пока печатаешь ник, мод подсказывает существующие ники, как обычные
команды.

Мод работает только на клиенте. Сервер мод не видит, поэтому команда работает
на любом сервере и в одиночной игре.

Версии для Minecraft 26.x лежат в ветках:
[`mc26.1`](https://github.com/DenkaGrief-creat/Profiles/tree/mc26.1),
[`mc26.2`](https://github.com/DenkaGrief-creat/Profiles/tree/mc26.2),
[`mc26.3`](https://github.com/DenkaGrief-creat/Profiles/tree/mc26.3),
[`mc26.4`](https://github.com/DenkaGrief-creat/Profiles/tree/mc26.4).

## Команды

| Команда | Что делает |
| --- | --- |
| `/profile` | профиль самого игрока |
| `/profile <nickname>` | профиль любого игрока |
| `/p <nickname>` | то же самое, коротко |
| `/compare <a> <b>` | сравнение двух профилей |
| `/top [kills\|deaths\|playtime]` | топ-200 игроков, 10 на странице |

## Что показывает окно

- фото профиля с сайта (Gravatar по хешу почты аккаунта);
- дату регистрации прямо под фото;
- плашку статуса: **PRIME**, **MODERATOR**, **ADMIN** или **MOD_DEVELOPER**
  у разработчиков мода (denkagrief, mokingbird);
- верхний ник (display name) и нижний ник (логин);
- клан и страну с [cm2news.xyz](https://cm2news.xyz);
- шкалу K/D: дуга или полоса, по центру число K/D;
- статистику в рамках: точность (убийства / выстрелы), рейтинг (из ответа
  сервера `/stats`, иначе MMR с сайта; рядом со значением — значок ранга:
  ступени I–III, ТОП-1…ТОП-10 или no_rank), время в игре, нанесённый урон,
  поставленные и раздефанные бомбы, выстрелы, число матчей из `/stats`,
  поднятые предметы;
- шкалу до следующего звания — тонкая полоса внизу рамки рейтинга и остаток
  очков в подсказке (пороги званий в `RankLadder.java`, часть из них — оценка).

Клик по блоку рейтинга открывает экран **статистики рейтинга**: лестницу
званий с прогрессом в PO до следующего звания и последние матчи ranked
competitive de. Экран обновляется клавишей **R** или **F5**.

Окно появляется плавно, цифры и полоса заполняются анимацией — в том числе
когда профиль взят из кеша.

Внизу окна видно, когда профиль был обновлён. Нажми **R** или **F5** — профиль
загрузится заново, в обход памяти.

Наведи мышь на рамку — появится подсказка, что значит цифра.

Кнопка с двумя листами рядом с шестерёнкой копирует строку профиля:
ник, K/D, звание, рейтинг и число матчей. Клик по нику копирует только ник.
Если фото нет, вместо него рисуется первая буква ника.

Если профиля нет на cherry.pizza, окно пишет «Игрок не найден» и показывает
кнопку «Повторить». Если профиля нет на cm2news, окно пишет «нет данных о клане».
Это не ошибка.

## Настройки

Кнопка с шестерёнкой в правом верхнем углу карточки открывает настройки:

- **цвет интерфейса** — ползунок оттенка: красятся фон, рамки, разделители,
  плашки и сами настройки;
- **прозрачность окна** — от 35 % до 100 %;
- **размер окна** — от 75 % до 125 %, окно также само вписывается в экран;
- **шкала K/D** — дуга или полоса;
- **блоки окна** — можно скрыть клан со страной и всю сетку статистики;
- **источник рейтинга** — сервер (`/stats`) или сайт; на серверах без команды
  `/stats` рейтинг сразу берётся с сайта;
- **звук кнопок** — включить или выключить щелчок;
- **профиль по клику в чате** — открывать профиль игрока по нажатию на ник в чате
  от мода или от сервера; мод перехватывает серверные команды `/stats`, `/profile`
  и `/player` и вместо них открывает своё окно профиля;
- **сброс** — вернуть все значения по умолчанию.

Настройки применяются сразу и хранятся в `config/cherryprof.json`.

Окно не ждёт сайт при повторном открытии: профиль и фото кешируются на 5 минут
на диске, а ответ `/stats` хранится 15 минут и переживает перезапуск игры.
Кеш, скачанные картинки и статистика лежат в `%LOCALAPPDATA%\Profiles`
(на Windows — `C:\Users\<имя>\AppData\Local\Profiles`); мод создаёт папку сам.

При запуске мод один раз проверяет последний релиз на GitHub и пишет в чат,
если вышла версия новее.

## Требования

| Что | Версия |
| --- | --- |
| Minecraft | 1.21.11 |
| Fabric Loader | 0.20.1 или новее |
| Fabric API | 0.141.7+1.21.11 или новее |
| Java | 21 или новее |

## Установка

1. Поставь Fabric Loader для 1.21.11.
2. Положи `fabric-api` в папку `mods`.
3. Положи `cherry-profile-1.0.jar` в папку `mods`.
4. Запусти игру.

Готовый файл можно взять в
[GitHub Releases](https://github.com/DenkaGrief-creat/Profiles/releases).

## Языки

Мод показывает надписи на русском и английском. Язык берётся из настроек игры
(`assets/cherryprof/lang/ru_ru.json` и `en_us.json`).

## Откуда данные

- **cherry.pizza**
- **gravatar.com** — фото по хешу почты.
- **cm2news.xyz** — клан, страна.
- **игровой сервер** — при открытии профиля мод один раз отправляет обычную
  команду `/stats <ник>` и показывает рейтинг из ответа; если сервер не ответил
  за 2 секунды или не знает команду `/stats`, остаётся MMR с сайта. Если сервер
  отвечает своим окном статистики, мод перехватывает пакеты открытия окна и
  диалога: окно не показывается вовсе, а его текст — заголовок с кастомным
  шрифтом сервера (декодируется по `font.json`), предметы контейнера или тело
  диалога — читается прямо из пакетов. Понимаются записи вида
  `Серебро I — 796 PO`, `Рейтинг: 1234` и `Рейтинг: PO`.

Доля «убийств/выстрел» считается как `убийства / выстрелы`: отдельного поля
точности в API нет.

## Логи

Все шаги пишутся в `logs/latest.log` с меткой `Профиль <ник>`: открытие окна,
загрузка, цифры, фото, клан, ошибки.

## Сборка

```bash
./gradlew build
```

Готовый мод лежит в `build/libs/cherry-profile-1.0.jar`. Для сборки нужен
JDK 25 (код компилируется под Java 21).

## Версии 26.x

Код для Minecraft 26.1–26.4 лежит в ветках `mc26.1`–`mc26.4` этого репозитория.
Для переноса изменений между версиями нужна соседняя папка с нужной веткой:

```bash
git worktree add ../Profiles-26.1 mc26.1   # или mc26.2 / mc26.3 / mc26.4
```

Общие файлы и различия имён классов переносит скрипт (по умолчанию — 26.1,
для других версий передайте номер):

```bash
python scripts/port-to-26.1.py        # 1.21.11 → 26.1
python scripts/port-to-26.1.py 26.2   # 1.21.11 → 26.2
python scripts/port-to-1.21.py        # 26.1 → 1.21.11
python scripts/port-to-1.21.py 26.2   # 26.2 → 1.21.11
```

После переноса соберите обе папки.

## Лицензия

MIT. Полный текст — в файле [`LICENSE`](LICENSE).

## English

**Profiles** is a client-side Fabric mod for **Minecraft 1.21.11** that
opens player profiles from [cherry.pizza](https://cherry.pizza) in-game.
Use `/profile [nickname]` (or `/p [nickname]`), `/compare <a> <b>` and
`/top [kills|deaths|playtime]`. It works on any server and in singleplayer; the
server doesn't need the mod.

Features: profile card with avatar, registration date, PRIME/MODERATOR/ADMIN/MOD_DEVELOPER
badge, clan and country, K/D bar or arc, statistics with rank icons; click the
rating block to open rating statistics with the PO rank ladder and recent
ranked competitive de matches; nickname suggestions; `/compare`; `/top` with
200 players (10 per page); settings for hue, opacity, window size, K/D style,
hidden blocks, rating source and button sounds; Russian and English UI;
5-minute profile/avatar cache and 15-minute `/stats` cache in
`%LOCALAPPDATA%\Profiles`; update check via GitHub Releases.

Requirements: Minecraft 1.21.11, Fabric Loader 0.20.1+, Fabric API, Java 21+.
Install: put Fabric API and `cherry-profile-1.0.jar` into the `mods` folder.

Minecraft 26.1 version: branch [`mc26.1`](https://github.com/DenkaGrief-creat/Profiles/tree/mc26.1)
(`cherry-profile-1.0+26.1.jar`, Java 25+, Fabric Loader 0.18.4+).

Links: [GitHub](https://github.com/DenkaGrief-creat/Profiles) ·
[Releases](https://github.com/DenkaGrief-creat/Profiles/releases) ·
[cherry.pizza](https://cherry.pizza). License: MIT (see [`LICENSE`](LICENSE)).
