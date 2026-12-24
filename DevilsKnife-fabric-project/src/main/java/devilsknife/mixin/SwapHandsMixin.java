package devilsknife.mixin;

import devilsknife.DevilsKnifeMod;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Catches the F key (swap hands) while the knife is held. */
@Mixin(ServerPlayNetworkHandler.class)
public abstract class SwapHandsMixin {
    @Shadow public ServerPlayerEntity player;

    @Inject(method = "onPlayerAction", at = @At("HEAD"), cancellable = true)
    private void devilsknife$swap(PlayerActionC2SPacket packet, CallbackInfo ci) {
        // first call is on the network thread; vanilla then re-runs this on the server thread
        if (!player.getServerWorld().getServer().isOnThread()) return;
        if (packet.getAction() == PlayerActionC2SPacket.Action.SWAP_ITEM_WITH_OFFHAND
                && DevilsKnifeMod.onSwapKey(player)) {
            ci.cancel();
        }
    }
}
