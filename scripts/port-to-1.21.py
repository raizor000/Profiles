"""Переносит код мода из папки 26.1 в папку 1.21.11.

Запуск из корня репозитория 1.21.11:
    python scripts/port-to-1.21.py

Скрипт — обратная версия scripts/port-to-26.1.py: копирует общие файлы
(они не зависят от версии игры) и переписывает официальные имена Minecraft
26.1 обратно в Yarn-имена 1.21.11.
"""

import re
import shutil
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
SOURCE = HERE.parent / "Profiles-26.1"

SOURCE_JAVA = SOURCE / "src/main/java/pizza/cherry/prof"
TARGET_JAVA = HERE / "src/main/java/pizza/cherry/prof"
SOURCE_LANG = SOURCE / "src/main/resources/assets/cherryprof/lang"
TARGET_LANG = HERE / "src/main/resources/assets/cherryprof/lang"

# Эти файлы одинаковые в обеих версиях: только Java, без классов Minecraft,
# кроме FabricLoader, который называется одинаково.
SHARED = ["ProfileData.java", "ProfileApi.java", "ProfileCache.java", "ProfileConfig.java", "ChatProfileClick.java"]

# Эти файлы рисуют, регистрируют команды или читают чат — имена классов различаются.
RENAMED = [
    "Lang.java",
    "CherryProfileClient.java",
    "ProfileScreen.java",
    "ProfileSettingsScreen.java",
    "CompareScreen.java",
    "ProfileStats.java",
]

REPLACEMENTS = [
    # Пакеты и классы.
    ("net.minecraft.network.chat.Component", "net.minecraft.text.Text"),
    ("net.minecraft.client.gui.GuiGraphicsExtractor", "net.minecraft.client.gui.DrawContext"),
    ("GuiGraphicsExtractor", "DrawContext"),
    ("net.minecraft.util.Mth", "net.minecraft.util.math.MathHelper"),
    ("net.minecraft.client.Minecraft", "net.minecraft.client.MinecraftClient"),
    ("net.minecraft.resources.Identifier", "net.minecraft.util.Identifier"),
    ("Identifier.fromNamespaceAndPath(", "Identifier.of("),
    ("net.minecraft.client.renderer.RenderPipelines", "net.minecraft.client.gl.RenderPipelines"),
    ("net.minecraft.client.renderer.texture.DynamicTexture",
     "net.minecraft.client.texture.NativeImageBackedTexture"),
    ("DynamicTexture", "NativeImageBackedTexture"),
    ("com.mojang.blaze3d.platform.NativeImage", "net.minecraft.client.texture.NativeImage"),
    ("net.minecraft.client.gui.screens.Screen", "net.minecraft.client.gui.screen.Screen"),
    ("net.minecraft.client.resources.sounds.SimpleSoundInstance",
     "net.minecraft.client.sound.PositionedSoundInstance"),
    ("SimpleSoundInstance", "PositionedSoundInstance"),
    ("net.minecraft.sounds.SoundEvents", "net.minecraft.sound.SoundEvents"),
    ("net.minecraft.client.input.MouseButtonEvent", "net.minecraft.client.gui.Click"),
    ("MouseButtonEvent", "Click"),
    # Методы и поля.
    ("Minecraft.getInstance().setScreen", "this.client.setScreen"),
    (".getConnection()", ".getNetworkHandler()"),
    (".getCommands()", ".getCommandDispatcher()"),
    (".sendCommand(", ".sendChatCommand("),
    ("extractRenderState(", "render("),
    ("public void onClose()", "public void close()"),
    ("super.onClose()", "super.close()"),
    (".pose()", ".getMatrices()"),
    ("context.blit(", "context.drawTexture("),
    ("dispatcher.register(", "DISPATCHER_REGISTER("),  # защита от замены ниже
    (".release(this.avatarId)", ".destroyTexture(this.avatarId)"),
    (".register(id, new NativeImageBackedTexture", ".registerTexture(id, new NativeImageBackedTexture"),
    ("DISPATCHER_REGISTER(", "dispatcher.register("),
    ("this.font", "this.textRenderer"),
    ("net.fabricmc.fabric.api.client.command.v2.ClientCommands",
     "net.fabricmc.fabric.api.client.command.v2.ClientCommandManager"),
    ("ClientCommands", "ClientCommandManager"),
]

# Одиночные слова: заменяем только целые имена, чтобы не портить комментарии.
WHOLE_WORDS = [
    ("Component", "Text"),
    ("Minecraft", "MinecraftClient"),
    ("Mth", "MathHelper"),
]


def convert(text: str) -> str:
    # Текст: в 26.1 он рисуется через context.text(font, ...), в 1.21.11 — через
    # drawTextWithShadow. Делаем это до замены this.font.
    text = re.sub(r"context\.text\(this\.font, text, 0, 0, (.*?), true\);",
                  r"context.drawTextWithShadow(this.textRenderer, text, 0, 0, \1);", text)

    for old, new in REPLACEMENTS:
        text = text.replace(old, new)

    for old, new in WHOLE_WORDS:
        text = re.sub(rf"\b{old}\b", new, text)

    # .screen → .currentScreen только у клиента, чтобы не задеть .screens в пакетах.
    text = re.sub(r"((?:MinecraftClient)\.getInstance\(\)|client)\.screen\b",
                  r"\1.currentScreen", text)

    # Ширина текста в 1.21.11 — getWidth (у картинки она и так getWidth).
    text = text.replace(".width(", ".getWidth(")

    # Звук кнопки.
    text = text.replace("PositionedSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F)",
                        "PositionedSoundInstance.ui(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F)")

    # Шрифт в 1.21.11 — TextRenderer из поля Screen.
    text = text.replace("import net.minecraft.client.gui.Font;\n", "")
    text = text.replace("Font renderer = this.textRenderer;", "TextRenderer renderer = this.textRenderer;")
    if "TextRenderer renderer" in text and "import net.minecraft.client.font.TextRenderer;" not in text:
        text = text.replace("import net.minecraft.client.MinecraftClient;",
                            "import net.minecraft.client.MinecraftClient;\n"
                            "import net.minecraft.client.font.TextRenderer;", 1)

    return text


def main() -> None:
    if not SOURCE.exists():
        raise SystemExit(f"Нет папки {SOURCE}. Скрипт ждёт рядом папку Profiles-26.1.")

    for name in SHARED:
        shutil.copy2(SOURCE_JAVA / name, TARGET_JAVA / name)
        print("копия      ", name)

    TARGET_LANG.mkdir(parents=True, exist_ok=True)
    for path in SOURCE_LANG.glob("*.json"):
        shutil.copy2(path, TARGET_LANG / path.name)
        print("копия языка", path.name)

    for name in RENAMED:
        text = (SOURCE_JAVA / name).read_text(encoding="utf-8")
        (TARGET_JAVA / name).write_text(convert(text), encoding="utf-8", newline="\r\n")
        print("перенос    ", name)

    print("Готово. Соберите 1.21.11: ./gradlew build")


if __name__ == "__main__":
    main()
