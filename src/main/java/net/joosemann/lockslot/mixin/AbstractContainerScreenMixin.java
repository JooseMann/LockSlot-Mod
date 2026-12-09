package net.joosemann.lockslot.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.joosemann.lockslot.LockSlot;
import net.joosemann.lockslot.client.HotkeyManager;
import net.joosemann.lockslot.data.LockedValues;
import net.joosemann.lockslot.networking.packets.LockInstancePayload;
import net.joosemann.lockslot.networking.packets.PlayerDataPayload;
import net.joosemann.lockslot.util.ClientHelperMethods;
import net.joosemann.lockslot.util.LockInstance;
import net.joosemann.lockslot.util.PacketData;
import net.joosemann.lockslot.util.PlayerLockData;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.*;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ListIterator;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin {

    @Shadow
    @Nullable
    protected Slot hoveredSlot;

    @Shadow
    protected int leftPos;

    @Shadow
    protected int topPos;

    @Unique
    @Nullable
    private final LocalPlayer player = Minecraft.getInstance().player;

    @Unique
    private int numLocksToggled = 0;

    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;getHoveredSlot(DD)Lnet/minecraft/world/inventory/Slot;"), method = "mouseClicked", cancellable = true)
    private void preventInventoryMouseClick(MouseButtonEvent mouseButtonEvent, boolean bl, CallbackInfoReturnable<Boolean> cir) {
        // Declare a few helper variables
        AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
        // Determine if this click should be prevented, based on whether the slot is locked.
        boolean shouldPreventClick = this.shouldPreventInput(screen);
        if (shouldPreventClick) {
            // Cancel the mouse click.
            cir.setReturnValue(false);
            cir.cancel();

            // Determine whether we should tell the player that the slot is locked.
            // Send the message unless:
            //   1) We add an item to an empty slot, or
            //   2) We add more of the same item to a locked slot
            if (this.hoveredSlot == null) return;
            ItemStack slotItem = this.hoveredSlot.getItem();
            ItemStack carriedItem = screen.getMenu().getCarried();
            // Can add to an empty slot so long as the item in the slot is empty
            boolean addToEmptySlot = slotItem.isEmpty();
            // Can add more to an item if the items are equal and the stack isn't already full
            boolean addMoreToSlot = slotItem.getItem().equals(carriedItem.getItem())
                    && slotItem.getCount() < carriedItem.getItem().getDefaultMaxStackSize();
            // Only in this case do we actually send the message
            if (!addToEmptySlot && !addMoreToSlot) ClientHelperMethods.displayLockMessage(this.player);
        }

    }

    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;hasItem()Z"), method = "keyPressed", cancellable = true)
    private void keyPressEvent(KeyEvent keyEvent, CallbackInfoReturnable<Boolean> cir) {
        // Helper variable, the current screen we are looking at.
        AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;

        // If the player tries to drop an item, make sure that the slot is not locked
        // If it is, prevent the item from being thrown.
        // Note: .options.keyDrop is the "dropping item" key, wrapping it in InputConstants.getKey() allows us
        // to get the keybind's numerical code to compare with the given keyEvent.
        if (keyEvent.input() == InputConstants.getKey(Minecraft.getInstance().options.keyDrop.saveString()).getValue()) {
            // Treat this like it's a click.
            boolean shouldPreventDrop = this.shouldPreventInput(screen);
            if (shouldPreventDrop) {
                cir.setReturnValue(false);
                ClientHelperMethods.displayLockMessage(this.player);
            }
        }
        // Locking slots mechanism
        // Like with keyDrop above, we wrap our custom keybind in InputConstants.getKey() to get the key's numerical code.
        else if (keyEvent.input() == InputConstants.getKey(HotkeyManager.getLockKeybind().saveString()).getValue()) {
            // Only allow locking slots in the inventory.
            if (!(screen instanceof InventoryScreen)) return;

            // Make sure the player is in a valid state (i.e., non-null and not in Creative/Spectator),
            // otherwise the mod's functionality is disabled.
            if (!ClientHelperMethods.validModState(this.player)) return;

            // Lock the slot itself.
            this.lockSlot(this.player, this.hoveredSlot);

            // Play a sound effect if we did actually lock this slot (i.e., not an invalid slot or error).
            if (this.hoveredSlot != null && !this.hoveredSlot.isFake()) {
                Minecraft client = Minecraft.getInstance();
                SoundInstance sound = SimpleSoundInstance.forUI(SoundEvents.AMETHYST_CLUSTER_HIT, 1.0f, 1.0f);
                client.getSoundManager().play(sound);
            }

            // Increment the number of total slots we've toggled
            this.numLocksToggled++;

            // After a certain amount of locks activated (10 here),
            // send a packet to make sure we haven't desynced from the server.
            if (this.numLocksToggled % 10 == 0) {
                // Get all of our lock data as is
                PlayerLockData playerData = new PlayerLockData(this.player.getStringUUID(), LockedValues.getLockedList());
                // Write as a packet and send it to the server
                PlayerDataPayload payload = new PlayerDataPayload(playerData, PacketData.PacketUse.CHECK_DESYNC);
                ClientPlayNetworking.send(payload);
            }
        }
    }

    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ClickType;)V"), method = "checkHotbarKeyPressed", cancellable = true)
    protected void hotbarKeyPressMixin(KeyEvent keyEvent, CallbackInfoReturnable<Boolean> cir) {
        // Here, a key press triggered a hotkey to or from a hotbar slot.
        // We need to check and make sure that both the slot hovered over and the corresponding hotbar slot are *not* locked.
        boolean canPress = this.allowHotkeyPress(keyEvent.input());
        if (!canPress) {
            cir.setReturnValue(false);
            cir.cancel();
        }
    }

    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ClickType;)V"), method = "checkHotbarMouseClicked", cancellable = true)
    protected void hotbarMouseClickMixin(MouseButtonEvent mouseButtonEvent, CallbackInfo ci) {
        // Like with hotbarKeyPressMixin above, this triggers when a mouse hotkey is pressed.
        // We need to make sure that slots are not locked before we let this key press go through.
        boolean canPress = this.allowHotkeyPress(mouseButtonEvent.input());
        if (!canPress) ci.cancel();
    }

    @Inject(at = @At(value = "TAIL"), method = "renderBackground")
    public void renderLocksMixin(GuiGraphics guiGraphics, int i, int j, float f, CallbackInfo ci) {
        // Render any slots that are locked

        // X and Y coordinate of the slot, which we'll need to render the lock background.
        int x, y;

        // We don't know what type of menu we're rendering at runtime
        // So we use a wildcard cast to get the screen, since screen.getMenu().getSlot(int) still works fine
        AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;

        // Don't try to render if there's no screen
        if (Minecraft.getInstance().screen == null) return;

        // Don't try to render if the player is in a state where mod functionality is disabled
        if (!ClientHelperMethods.validModState(this.player)) return;

        ListIterator<LockInstance> itr = LockedValues.getLockedListIterator();
        LockInstance lock;
        Slot referenceSlot = screen.getMenu().getSlot(ClientHelperMethods.getTopLeftSlotIndex(screen));

        // Now render each individual lock
        while (itr.hasNext()) {
            lock = itr.next();

            // Make sure to account for the first element
            if (itr.previousIndex() == -1) {
                lock = itr.previous();
                itr.next();
            }

            // X and Y position for every slot, offset by the position of the reference (top left) slot and the top left of the container.
            // (Note: we need the leftPos and topPos because referenceSlot is still in reference to the container, not the window)
            x = referenceSlot.x + lock.x() + this.leftPos;
            y = referenceSlot.y + lock.y() + this.topPos;

            // Some locks should not always be shown (e.g., armor slots)
            // We only show these slots in the inventory, as that is the only place we will see them
            if (!lock.alwaysEnabled() && !(screen instanceof InventoryScreen)) continue;

            // Render the lock icon itself, given by the color 0xffff9c9c (a light red in ARGB)
            guiGraphics.fill(x, y, x + 16, y + 16, 0xffff9c9c);
        }
    }

    // Determines whether a hotkey can go through or not, based only on the key's index.
    // This abstracts away from keyboard presses vs. mouse clicks, as the underlying logic is the same.
    @Unique
    private boolean allowHotkeyPress(int keyIndex) {
        // Narrow out edge cases: if the slot we are hotkeying to is null, then just return false.
        if (this.hoveredSlot == null) return false;

        // Declare some useful variables
        AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
        KeyMapping keySwapOffhand = Minecraft.getInstance().options.keySwapOffhand;

        // Figure out which hotbar index we are looking at

        KeyMapping correspondingKey = null;

        // Check for 1-9 hotkeys
        for (KeyMapping key : Minecraft.getInstance().options.keyHotbarSlots) {
            // Check for the same ASCII code -> same key
            if (keyIndex == InputConstants.getKey(key.saveString()).getValue()) {
                correspondingKey = key;
                break;
            }
        }

        // Check for offhand hotkey as well
        if (keyIndex == InputConstants.getKey(keySwapOffhand.saveString()).getValue()) {
            correspondingKey = keySwapOffhand;
        }

        if (correspondingKey == null) {
            // Could not find corresponding hotbar key, send a warning and stop.
            // Note: keyIndex holds the ASCII code, so casting to char just gives the corresponding character.
            LockSlot.LOGGER.warn("Could not find hotbar key corresponding to key press {}.", (char) keyIndex);
            return false;
        }

        // Index in the hotbar. The default key is the corresponding index as a string (starting from "1"),
        // and it's value is it's ASCII number (1 is 49, 2 is 50, 3 is 51, ..., 9 is 57).
        // So we offset the value by 49 to get indexes 0 through 8 (inclusive).
        // We then add back 27 to make this index refer to the hotbar, instead of the top row of the inventory.
        int hotbarIndex = (correspondingKey.getDefaultKey().getValue() - 49) + 27;

        // This logic does not hold if we are not dealing with the hotbar (i.e., we are dealing with the offhand).
        // Change that index accordingly.
        if (correspondingKey.equals(keySwapOffhand)) {
            hotbarIndex = 36; // Index of the offhand's slot (row 4, column 0).
        }

        // Check if the hotbar slot itself is locked.
        if (LockedValues.determineSlotLockStatus(hotbarIndex)) {
            // The hotbar slot here is locked, we need to prevent the hotkey.
            ClientHelperMethods.displayLockMessage(this.player);
            return false;
        }

        // Now check if the other slot we want to hotkey to is locked.
        if (this.shouldPreventInput(screen)) {
            // The other slot is locked, so we need to prevent this key press.
            ClientHelperMethods.displayLockMessage(this.player);
            return false;
        }

        // If neither slot is locked, then the key press can go through. Return true to indicate this.
        return true;
    }

    @Unique
    private int calculateAdjustedIndex(Slot slot) {
        if (this.player == null) return -1;

        // Calculate our slot index relative to the top-left inventory slot (index 9).
        return slot.index - ClientHelperMethods.getTopLeftSlotIndex((AbstractContainerScreen<?>) (Object) this);
    }

    /**
     * This method determines if an input should be allowed to go through,
     * depending on whether the corresponding slot is locked, then returns
     * a boolean describing whether the input should be canceled.
     *
     * @param screen The current screen we are looking at.
     * @return {@code true} if an input should be prevented, or {@code false} if nothing should be done.
     */
    @Unique
    private boolean shouldPreventInput(AbstractContainerScreen<?> screen) {
        // First ensure the mod's functionality is enabled.
        if (!ClientHelperMethods.validModState(this.player)) return false;

        // Don't attempt to prevent an input on a null slot.
        // (Note: hoveredSlot is the slot that the input would affect).
        if (this.hoveredSlot == null) return true;

        // Now determine if this slot is locked.
        int adjustedIndex = calculateAdjustedIndex(this.hoveredSlot);
        boolean alwaysShow = (adjustedIndex >= 0 && adjustedIndex <= 35) || screen instanceof InventoryScreen;

        // Then get the data from LockedValues, and use it to determine if this input should be canceled.
        return LockedValues.determineSlotLockStatus(adjustedIndex, alwaysShow);
    }

    /**
     * Locks the single slot given by {@code slot}.
     *
     * @param player The current player whose data needs to be updated.
     * @param slot The slot to lock.
     */
    @Unique
    private void lockSlot(Player player, @Nullable Slot slot) {
        // Do nothing if the slot itself is null or fake.
        // A "fake" slot is one where items can not be placed in it. For example, the result crafting slot.
        if (slot == null || slot.isFake()) return;

        // Note: We are in the inventory, so the top-left slot is always index 9.
        Slot topLeftSlot = player.inventoryMenu.getSlot(9);

        // Everything is in reference to the top-left slot.
        // So, subtract the index, x, and y values respectively to base it on that.
        int adjustedIndex = this.calculateAdjustedIndex(slot); // Does the calculation for us.
        int adjustedX = slot.x - topLeftSlot.x;
        int adjustedY = slot.y - topLeftSlot.y;

        // Find the row and column of the slot in the inventory.
        int row, col;

        // Non-negative indexes indicate that we are in the core 36 inventory slots
        if (adjustedIndex >= 0) {
            // Default row/col calculations
            row = adjustedIndex / 9;
            col = adjustedIndex % 9;
        }
        else {
            // Negative indexes indicate that we need to use the "extras" row.
            row = 4; // Additional row (for armor, offhand, etc.) is denoted by index 4
            col = (adjustedIndex + 9) % 9; // Offset the adjusted index by 9 as to get positive values from % 9
        }

        // Determines if this slot should always be shown or not.
        // It only should be if we are in the core inventory, as additional slots are only rendered in the inventory.
        // (Note: row is always >= 0 here, so we can check the core inventory rows 0 - 3 this way).
        boolean alwaysEnabled = row <= 3;

        // This reflects the updated value for this slot (i.e., now locked -> true)
        boolean isLocked = LockedValues.swapLockedArrayValue(row, col);

        // Create the LockInstance itself.
        LockInstance lock = new LockInstance(adjustedIndex, adjustedX, adjustedY, alwaysEnabled);

        // Push or pop the slot to or from the list of locked slots,
        // and inform the server that this data has updated.
        if (isLocked) {
            LockedValues.pushLockedSlot(lock);
            // Tell the server that this slot is now locked.
            LockInstancePayload packet = new LockInstancePayload(lock, PacketData.PacketUse.LOCKING);
            ClientPlayNetworking.send(packet);
        }
        else {
            LockedValues.popLockedSlot(lock);
            // Likewise, tell the server that this slot is now unlocked.
            LockInstancePayload packet = new LockInstancePayload(lock, PacketData.PacketUse.UNLOCKING);
            ClientPlayNetworking.send(packet);
        }
    }
}
