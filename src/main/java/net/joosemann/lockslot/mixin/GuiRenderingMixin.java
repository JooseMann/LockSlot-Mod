package net.joosemann.lockslot.mixin;

import net.joosemann.lockslot.data.LockConfigData;
import net.joosemann.lockslot.data.LockedValues;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public class GuiRenderingMixin {
    @Inject(at = @At("HEAD"), method = "renderSlot")
    private void renderHotbarLocksMixin(GuiGraphics guiGraphics, int i, int j, DeltaTracker deltaTracker,
                                        Player player, ItemStack itemStack, int k, CallbackInfo ci) {
        // First make sure that we should be rendering in the HUD (by the config option)
        if (!LockConfigData.shouldRenderHUDLocks()) return;

        // Only display hotbar locks if not in creative/spectator mode (as functionality is disabled then).
        GameType mode = player.gameMode();
        if (mode == null || mode.equals(GameType.CREATIVE) || mode.equals(GameType.SPECTATOR)) return;

        // Base lock color in ARGB format.
        // Equal to the base color used elsewhere, but is slightly transparent to account for the hotbar background.
        int lockColor = 0xddff9c9c;

        // We want to render an icon under the item if that slot is locked.
        // The slot's index is given by k - 1 (the - 1 is needed to offset k from index 1 to index 0),
        // but may be k - 1 = 9 if dealing with the offhand. In that case, check the offhand slot directly.
        if (k >= 10) { // Use >= as a fallback to avoid a potential ArrayIndexOutOfBoundsException otherwise.
            if (LockedValues.getLockedValue(4, 0)) {
                // (i, j) is the xy-coordinate pair of the slot itself, and the slot is 16 units wide.
                guiGraphics.fill(i, j, i + 16, j + 16, lockColor);
            }
        }
        // Row 3 refers to the hotbar.
        else if (LockedValues.getLockedValue(3, k - 1)) {
            // Note: These render the lock icon *behind* the item (as this runs before the rest of renderSlot() does).
            guiGraphics.fill(i, j, i + 16, j + 16, lockColor);
        }
    }
}
