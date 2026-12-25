package pizza.cherry.prof.mixin;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.network.packet.s2c.play.GameJoinS2CPacket;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenScreenS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListHeaderS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.ScreenHandlerSlotUpdateS2CPacket;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pizza.cherry.prof.LocalMatchStats;
import pizza.cherry.prof.ProfileStats;

import java.util.UUID;

/**
 * Окно статистики, которое сервер открывает вместо чата, скрывается сразу после открытия,
 * а его содержимое читается из пакетов — игрок окна не видит. Клик по нику в чате
 * может открыть профиль мода вместо серверной команды.
 */
@Mixin(net.minecraft.client.network.ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {
	@Inject(method = "runClickEventCommand", at = @At("HEAD"), cancellable = true)
	private void cherryprof$profileFromChatClick(String command, Screen screen, CallbackInfo ci) {
		if (ProfileStats.openProfileFromChatClick(command)) {
			ci.cancel();
		}
	}

	@Inject(method = "onOpenScreen", at = @At("TAIL"))
	private void cherryprof$hideStatsWindow(OpenScreenS2CPacket packet, CallbackInfo ci) {
		ProfileStats.hideServerWindow(packet.getSyncId(), packet.getName().getString());
	}

	@Inject(method = "onInventory", at = @At("HEAD"))
	private void cherryprof$readStatsItems(InventoryS2CPacket packet, CallbackInfo ci) {
		ProfileStats.onServerWindowItems(packet.syncId(), packet.contents());
	}

	@Inject(method = "onScreenHandlerSlotUpdate", at = @At("HEAD"))
	private void cherryprof$readStatsSlot(ScreenHandlerSlotUpdateS2CPacket packet, CallbackInfo ci) {
		ProfileStats.onServerWindowSlot(packet.getSyncId(), packet.getSlot(), packet.getStack());
	}

	@Inject(method = "onGameJoin", at = @At("HEAD"))
	private void cherryprof$startMatchWatch(GameJoinS2CPacket packet, CallbackInfo ci) {
		LocalMatchStats.resetPending();
	}

	@Inject(method = "onPlayerListHeader", at = @At("TAIL"))
	private void cherryprof$watchTabList(PlayerListHeaderS2CPacket packet, CallbackInfo ci) {
		Text header = packet.header();
		Text footer = packet.footer();
		LocalMatchStats.observeTab(header != null ? header.getString() : "",
				footer != null ? footer.getString() : "");
	}

	@Inject(method = "onPlayerList", at = @At("TAIL"))
	private void cherryprof$watchTabRows(PlayerListS2CPacket packet, CallbackInfo ci) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			return;
		}
		GameProfile self = client.getGameProfile();
		if (self == null) {
			return;
		}
		UUID selfId = self.id();
		String selfName = self.name();
		for (PlayerListS2CPacket.Entry entry : packet.getEntries()) {
			if (entry == null) {
				continue;
			}
			boolean local = selfId != null && selfId.equals(entry.profileId());
			GameProfile profile = entry.profile();
			if (!local && selfName != null && profile != null) {
				local = selfName.equalsIgnoreCase(profile.name());
			}
			if (!local) {
				continue;
			}
			Text display = entry.displayName();
			if (display == null) {
				continue;
			}
			String nickname = profile != null && profile.name() != null ? profile.name() : selfName;
			LocalMatchStats.observeRow(nickname, display.getString());
		}
	}
}
