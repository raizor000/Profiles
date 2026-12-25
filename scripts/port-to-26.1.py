"""Переносит код мода из папки 1.21.11 в папку 26.1.

Запуск из корня репозитория 1.21.11:
    python scripts/port-to-26.1.py

Скрипт копирует общие файлы (они не зависят от версии игры) и переписывает
имена классов Minecraft: в 1.21.11 разметка Yarn, в 26.1 — официальная.
После запуска соберите обе версии.
"""

import re
import shutil
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
TARGET = HERE.parent / "Profiles-26.1"

SOURCE_JAVA = HERE / "src/main/java/pizza/cherry/prof"
TARGET_JAVA = TARGET / "src/main/java/pizza/cherry/prof"
SOURCE_MIXINS = SOURCE_JAVA / "mixin"
TARGET_MIXINS = TARGET_JAVA / "mixin"
SOURCE_LANG = HERE / "src/main/resources/assets/cherryprof/lang"
TARGET_LANG = TARGET / "src/main/resources/assets/cherryprof/lang"
SOURCE_RESOURCES = HERE / "src/main/resources"
TARGET_RESOURCES = TARGET / "src/main/resources"

# Миксины используют имена классов и методов, которые в версиях различаются.
MIXINS = [
    "ClientCommonNetworkHandlerMixin.java",
    "ClientPlayNetworkHandlerMixin.java",
]

# Эти файлы одинаковые в обеих версиях: только Java, без классов Minecraft,
# кроме FabricLoader, который называется одинаково.
SHARED = [
    "ProfileData.java", "ProfileApi.java", "ProfileCache.java", "ProfileConfig.java",
    "ProfileStore.java", "RankLadder.java", "RankedMatches.java", "TopApi.java", "Cm2Api.java", "PlayerExtra.java",
    "ChatProfileClick.java",
]

# Эти файлы рисуют или регистрируют команды, поэтому имена классов различаются.
RENAMED = [
    "Lang.java",
    "RankIcons.java",
    "NicknameSuggestions.java",
    "CherryProfileClient.java",
    "ProfileScreen.java",
    "RatingStatsScreen.java",
    "ProfileSettingsScreen.java",
    "CompareScreen.java",
    "ProfileStats.java",
    "TopScreen.java",
    "UpdateCheck.java",
]

REPLACEMENTS = [
    # Пакеты и классы.
    ("net.minecraft.text.Text", "net.minecraft.network.chat.Component"),    ("Text.translatable", "Component.translatable"),
    ("Text.literal", "Component.literal"),
    ("net.minecraft.client.gui.DrawContext", "net.minecraft.client.gui.GuiGraphicsExtractor"),
    ("net.minecraft.util.math.MathHelper", "net.minecraft.util.Mth"),
    ("net.minecraft.client.MinecraftClient", "net.minecraft.client.Minecraft"),
    ("MinecraftClient", "Minecraft"),
    ("MathHelper", "Mth"),
    ("DrawContext", "GuiGraphicsExtractor"),
    ("net.minecraft.util.Identifier", "net.minecraft.resources.Identifier"),
    ("Identifier.of(", "Identifier.fromNamespaceAndPath("),
    ("net.minecraft.client.gl.RenderPipelines", "net.minecraft.client.renderer.RenderPipelines"),
    ("net.minecraft.client.texture.NativeImageBackedTexture",
     "net.minecraft.client.renderer.texture.DynamicTexture"),
    ("NativeImageBackedTexture", "DynamicTexture"),
    ("net.minecraft.client.texture.NativeImage", "com.mojang.blaze3d.platform.NativeImage"),
    ("net.minecraft.client.gui.screen.Screen", "net.minecraft.client.gui.screens.Screen"),
    ("net.minecraft.client.sound.PositionedSoundInstance",
     "net.minecraft.client.resources.sounds.SimpleSoundInstance"),
    ("PositionedSoundInstance", "SimpleSoundInstance"),
    ("net.minecraft.sound.SoundEvents", "net.minecraft.sounds.SoundEvents"),
    ("net.minecraft.client.gui.Click", "net.minecraft.client.input.MouseButtonEvent"),
    ("net.minecraft.client.gui.DrawContext", "net.minecraft.client.gui.GuiGraphicsExtractor"),
    ("net.minecraft.client.gui.screen.ingame.HandledScreen",
     "net.minecraft.client.gui.screens.inventory.AbstractContainerScreen"),
    ("net.minecraft.client.gui.screen.dialog.DialogScreen",
     "net.minecraft.client.gui.screens.dialog.DialogScreen"),
    ("net.minecraft.dialog.body.PlainMessageDialogBody", "net.minecraft.server.dialog.body.PlainMessage"),
    ("net.minecraft.dialog.body.ItemDialogBody", "net.minecraft.server.dialog.body.ItemBody"),
    ("net.minecraft.dialog.body.DialogBody", "net.minecraft.server.dialog.body.DialogBody"),
    ("net.minecraft.dialog.type.Dialog", "net.minecraft.server.dialog.Dialog"),
    ("PlainMessageDialogBody", "PlainMessage"),
    ("ItemDialogBody", "ItemBody"),
    ("var stack = itemBody.item();", "var stack = itemBody.item().create();"),
    ("net.minecraft.component.DataComponentTypes", "net.minecraft.core.component.DataComponents"),
    # Раньше общей замены HandledScreen, иначе выйдет closeAbstractContainerScreen.
    (".closeHandledScreen()", ".closeContainer()"),
    ("HandledScreen", "AbstractContainerScreen"),
    ("DataComponentTypes", "DataComponents"),
    # Методы и поля.
    ("Text message", "Component message"),
    ("Text text", "Component text"),
    ("net.minecraft.item.ItemStack", "net.minecraft.world.item.ItemStack"),
    ("Click click", "MouseButtonEvent click"),
    ("net.minecraft.client.input.KeyInput", "net.minecraft.client.input.KeyEvent"),
    ("KeyInput", "KeyEvent"),
    (".inGameHud", ".gui"),
    (".getChatHud()", ".getChat()"),
    (".addMessage(", ".addClientSystemMessage("),
    (".getPlayerList()", ".getOnlinePlayers()"),
    (".keyboard.setClipboard(", ".keyboardHandler.setClipboard("),
    (".getNetworkHandler()", ".getConnection()"),
    (".getCommandDispatcher()", ".getCommands()"),
    (".sendChatCommand(", ".sendCommand("),
    (".getScreenHandler()", ".getMenu()"),
    (".getStack()", ".getItem()"),
    ("stack.getName()", "stack.getHoverName()"),
    ("drawTexture(", "blit("),
    ("this.textRenderer", "this.font"),
    ("this.client.setScreen", "Minecraft.getInstance().setScreen"),
    # Сначала длинное имя: иначе .currentScreen съест его начало.
    ("currentScreenHandler", "containerMenu"),
    (".currentScreen", ".screen"),
    ("getMatrices()", "pose()"),
    ("drawTexture", "blit"),
    ("destroyTexture", "release"),
    ("registerTexture", "register"),
    ("public void render(GuiGraphicsExtractor context", "public void extractRenderState(GuiGraphicsExtractor context"),
    ("public void close()", "public void onClose()"),
    ("super.close()", "super.onClose()"),
    ("net.fabricmc.fabric.api.client.command.v2.ClientCommandManager",
     "net.fabricmc.fabric.api.client.command.v2.ClientCommands"),
    ("ClientCommandManager", "ClientCommands"),
    # Скрытое серверное окно: обработчик и его закрытие.
    (".syncId", ".containerId"),
]

# Миксины: в 1.21.11 — Yarn, в 26.1 — официальные имена и пакеты.
MIXIN_REPLACEMENTS = [
    ("net.minecraft.client.network.ClientCommonNetworkHandler",
     "net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl"),
    ("net.minecraft.client.network.ClientPlayNetworkHandler",
     "net.minecraft.client.multiplayer.ClientPacketListener"),
    ("net.minecraft.client.gui.screen.Screen",
     "net.minecraft.client.gui.screens.Screen"),
    ("runClickEventCommand", "sendUnattendedCommand"),
    ("net.minecraft.network.packet.s2c.common.ShowDialogS2CPacket",
     "net.minecraft.network.protocol.common.ClientboundShowDialogPacket"),
    ("net.minecraft.network.packet.s2c.play.OpenScreenS2CPacket",
     "net.minecraft.network.protocol.game.ClientboundOpenScreenPacket"),
    ("net.minecraft.network.packet.s2c.play.InventoryS2CPacket",
     "net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket"),
    ("net.minecraft.network.packet.s2c.play.ScreenHandlerSlotUpdateS2CPacket",
     "net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket"),
    ("ShowDialogS2CPacket", "ClientboundShowDialogPacket"),
    ("OpenScreenS2CPacket", "ClientboundOpenScreenPacket"),
    ("InventoryS2CPacket", "ClientboundContainerSetContentPacket"),
    ("ScreenHandlerSlotUpdateS2CPacket", "ClientboundContainerSetSlotPacket"),
    ("onShowDialog", "handleShowDialog"),
    ("onOpenScreen", "handleOpenScreen"),
    ("onInventory", "handleContainerContent"),
    ("onScreenHandlerSlotUpdate", "handleContainerSetSlot"),
    ("packet.getSyncId()", "packet.getContainerId()"),
    ("packet.syncId()", "packet.containerId()"),
    ("packet.contents()", "packet.items()"),
    ("packet.getName()", "packet.getTitle()"),
    ("packet.getStack()", "packet.getItem()"),
]


def convert_mixin(text: str) -> str:
    for old, new in MIXIN_REPLACEMENTS:
        text = text.replace(old, new)
    return text


def convert(text: str) -> str:
    for old, new in REPLACEMENTS:
        text = text.replace(old, new)

    # Текст в 26.1 рисуется через context.text(font, ...).
    text = re.sub(r"context\.drawTextWithShadow\(this\.font, text, 0, 0, withAlpha\(([^;]+)\)\);",
                  r"context.text(this.font, text, 0, 0, withAlpha(\1), true);", text)
    text = re.sub(r"context\.drawTextWithShadow\(this\.font, text, 0, 0, ([^;]+)\);",
                  r"context.text(this.font, text, 0, 0, \1, true);", text)

    # Ширина текста в 26.1 — font.width, у картинки остаётся getWidth.
    text = text.replace(".getWidth(", ".width(")
    text = text.replace("image.width()", "image.getWidth()")

    # Звук кнопки.
    text = text.replace("SimpleSoundInstance.ui(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F)",
                        "SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F)")

    # Шрифт берётся из поля Screen (font), отдельный импорт не нужен.
    text = text.replace("import net.minecraft.client.font.TextRenderer;\n", "")
    text = text.replace("TextRenderer renderer = this.font;", "Font renderer = this.font;")
    if "Font renderer" in text and "import net.minecraft.client.gui.Font;" not in text:
        text = text.replace("import net.minecraft.client.Minecraft;",
                            "import net.minecraft.client.Minecraft;\nimport net.minecraft.client.gui.Font;", 1)

    return text


def main() -> None:
    if not TARGET.exists():
        raise SystemExit(f"Нет папки {TARGET}. Скрипт ждёт рядом папку Profiles-26.1.")

    for name in SHARED:
        shutil.copy2(SOURCE_JAVA / name, TARGET_JAVA / name)
        print("копия      ", name)

    TARGET_LANG.mkdir(parents=True, exist_ok=True)
    for path in SOURCE_LANG.glob("*.json"):
        shutil.copy2(path, TARGET_LANG / path.name)
        print("копия языка", path.name)

    rank_source = SOURCE_RESOURCES / "assets/cherryprof/textures/gui/ranks"
    rank_target = TARGET_RESOURCES / "assets/cherryprof/textures/gui/ranks"
    if rank_source.exists():
        rank_target.mkdir(parents=True, exist_ok=True)
        icons = list(rank_source.glob("*.png"))
        for path in icons:
            shutil.copy2(path, rank_target / path.name)
        print("копия значков рангов", len(icons))

    for name in RENAMED:
        text = (SOURCE_JAVA / name).read_text(encoding="utf-8")
        (TARGET_JAVA / name).write_text(convert(text), encoding="utf-8", newline="\r\n")
        print("перенос    ", name)

    TARGET_MIXINS.mkdir(parents=True, exist_ok=True)
    for name in MIXINS:
        text = (SOURCE_MIXINS / name).read_text(encoding="utf-8")
        (TARGET_MIXINS / name).write_text(convert_mixin(text), encoding="utf-8", newline="\r\n")
        print("миксин     ", name)

    mixins_json = (SOURCE_RESOURCES / "cherryprof.mixins.json").read_text(encoding="utf-8")
    # 26.1 не обфусцирован: имена классов в миксинах совпадают с рантаймом, refmap не нужен.
    mixins_json = re.sub(r'^\s*"refmap":.*\n', '', mixins_json, flags=re.MULTILINE)
    (TARGET_RESOURCES / "cherryprof.mixins.json").write_text(
        mixins_json.replace("JAVA_21", "JAVA_25"), encoding="utf-8", newline="\r\n")
    print("перенос     cherryprof.mixins.json")

    print("Готово. Соберите обе версии: ./gradlew build в обеих папках.")


if __name__ == "__main__":
    main()
