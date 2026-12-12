package net.joosemann.lockslot.mixin;

import net.joosemann.lockslot.data.LockedValues;
import net.joosemann.lockslot.util.ClientHelperMethods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Shadow
    @Nullable
    public LocalPlayer player;

    /**
     * Mix into Minecraft's {@code handleKeybinds()} method to
     * prevent hotkey presses that bypass the LockSlot system.<br>
     * Here, we target {@link net.minecraft.client.multiplayer.ClientPacketListener#send(Packet)},
     * which happens when attempting to swap an item with the offhand.
     *
     * @param ci Information to give back to the original method,
     *           dictating what should be done after our code runs.
     *           This allows us to cancel sending that packet if
     *           locked slots disallow the offhand from swapping.
     */
    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;" +
            "send(Lnet/minecraft/network/protocol/Packet;)V"), method = "handleKeybinds", cancellable = true)
    private void preventInvalidOffhandSwap(CallbackInfo ci) {
        // We'll need the player, so do nothing if null
        if (this.player == null) return;

        // We don't want to allow an offhand swap if either the offhand slot is locked
        // or the corresponding selected hotbar slot is locked
        int selectedSlot = this.player.getInventory().getSelectedSlot();

        // The offhand is given by row 4, index 0. The hotbar is given by row 3.
        if (LockedValues.getLockedValue(4, 0) || LockedValues.getLockedValue(3, selectedSlot)) {
            // Inform the player that the slot is locked, and cancel the keypress.
            ClientHelperMethods.displayLockMessage(this.player);
            ci.cancel();
        }
    }
}
