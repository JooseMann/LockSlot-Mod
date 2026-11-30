package net.joosemann.lockslot.networking.handlers;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.joosemann.lockslot.data.LockConfigData;
import net.joosemann.lockslot.data.ServerLockedValues;
import net.joosemann.lockslot.networking.packets.ModConfigPayload;
import net.joosemann.lockslot.networking.packets.PlayerDataPayload;
import net.joosemann.lockslot.networking.packets.LockInstancePayload;
import net.joosemann.lockslot.util.ClientHelperMethods;
import net.joosemann.lockslot.util.LockInstance;
import net.joosemann.lockslot.util.PacketData;
import net.joosemann.lockslot.util.ServerHelperMethods;

import java.util.Arrays;
import java.util.ListIterator;
import java.util.Optional;
import java.util.UUID;

public class ServerNetworkHandlers {

    /**
     * Registers all server-side network handlers on mod initialization.
     */
    public static void registerServerReceivers() {
        // Add LockInstance Packet
        // Received from the client when the list of locked slots is updated.
        // Used to keep the client and the server in sync with the list of locked slots.
        ServerPlayNetworking.registerGlobalReceiver(LockInstancePayload.ID, (payload, context) -> {
            // If we are playing on a dedicated server, make sure to update locked values there as well
            if (context.server().isDedicatedServer()) {
                // Get the lock and its row & column indices
                LockInstance lock = payload.lock();
                int rowIndex = lock.index() / 9;
                int colIndex = lock.index() % 9;

                // Adjust the row and column index to account for offhand/armor slots, if needed
                if (lock.index() < 0) {
                    rowIndex = 4; // Additional row for armor, offhand, etc.
                    colIndex = (lock.index() + 9) % 9; // Offset the index by 9 as to get positive values from % 9
                }

                // Check if we are adding or removing this LockInstance from the list
                if (payload.use().equals(PacketData.PacketUse.LOCKING)) { // Adding
                    ServerLockedValues.pushLockedSlot(context.player().getUUID(), lock);
                } else if (payload.use().equals(PacketData.PacketUse.UNLOCKING)) { // Removing
                    ServerLockedValues.popLockedSlot(context.player().getUUID(), lock);
                }

                // Swap the corresponding value on the boolean array for this player.
                ServerLockedValues.toggleMapArrayLock(context.player().getUUID(), rowIndex, colIndex);
            }
        });

        // Data Check & Data Update Packets
        // Received from the client when:
        //   1. We need to make sure that the locks haven't desynced, or
        //   2. We need to directly update lock data on the server-side.
        // In either case, this is done to resync with the data from the client if necessary.
        ServerPlayNetworking.registerGlobalReceiver(PlayerDataPayload.ID, (payload, context) -> {
            if (payload.packetUse().equals(PacketData.PacketUse.CHECK_DESYNC)) {
                checkDesync(payload, context);
            }
            else if (payload.packetUse().equals(PacketData.PacketUse.UPDATE_LOCK_DATA)) {
                updateData(payload, context);
            }
        });

        // Update Player Config Packet
        // Received by the client in one of the following scenarios:
        //   1. Whenever a client updates their config, and the server needs to be aware of the change.
        //   2. The client sends their config, after a request by the server (with PacketData.PacketUse.REQUEST_DATA).
        // In both cases, that means this server-side code is for a dedicated server.
        // Both cases use PacketData.PacketUse.UPDATE_CONFIG, so there is no need to check for it.
        ServerPlayNetworking.registerGlobalReceiver(ModConfigPayload.ID, (payload, context) -> {
            if (context.server().isDedicatedServer()) {
                LockConfigData.setShouldLockPickupsForPlayer(context.player().getUUID(), payload.newValue());
            }
        });
    }

    private static void checkDesync(PlayerDataPayload payload, ServerPlayNetworking.Context context) {
        // We want to check for desyncs in data. These desyncs will not happen in an integrated server
        // (i.e., singleplayer), so only go check for possible desyncs in a dedicated (multiplayer) server.
        if (context.server().isDedicatedServer()) {
            // Check if the data present in the packet matches what we have on the server.

            // Useful helper variables
            boolean dataMatches = true; // Whether the data matches by the end
            int lockIndex; // Index of the lock we're looking at
            UUID uuid = UUID.fromString(payload.data().uuid()); // Player UUID (convert from String to UUID)
            ListIterator<LockInstance> itr = payload.data().locks().listIterator(); // Lock data to check against

            // Check every lock value in the list, make sure they all match.
            while (itr.hasNext()) {
                // Make sure we count the first element in the list
                if (itr.previousIndex() == -1) {
                    itr.next();
                    lockIndex = itr.previous().index();
                    itr.next();
                } else {
                    lockIndex = itr.next().index();
                }

                // Calculate the row and column of the slot based on its index
                int row = lockIndex / 9;
                int col = lockIndex % 9;

                // Check for a negative index. In that case, we are trying to lock something other than
                // the core inventory (e.g., armor) and need to shift the row and col values to reflect that.
                if (lockIndex < 0) {
                    row = 4; // Additional row for armor, offhand, etc.
                    col = (lockIndex + 9) % 9; // Offset the lock index by 9 as to get positive values from % 9
                }

                // Get the lock status
                Optional<Boolean> isLocked = ServerLockedValues.getLockedMapArrayValue(uuid, row, col);

                // Check if this slot is locked (isLocked is true)
                if (!(isLocked.isPresent() && isLocked.get())) {
                    // Slot is *not* locked, we need to resync locks.
                    dataMatches = false;
                    break;
                }
            }

            // If the data still matches, then we are still in sync and our work is done
            if (dataMatches) return;

            // Otherwise, we have to resync the data.
            // Reset server-side values, and update them based on what we have in `payload`.

            // Overwrite lockedMapList with the new values we were given.
            ServerLockedValues.lockedListInit(uuid, payload.data().locks());

            // Create a new Boolean[][] to overwrite lockedMapArray with.
            Boolean[][] updatedLocks = new Boolean[5][9];
            for (Boolean[] booleans : updatedLocks) {
                Arrays.fill(booleans, false);
            }

            // Go back through our given list of locks and recalculate which indexes need to be locked.
            itr = payload.data().locks().listIterator(); // Reset itr
            while (itr.hasNext()) {
                // Make sure we count the first element in the list
                if (itr.previousIndex() == -1) {
                    itr.next();
                    lockIndex = itr.previous().index();
                    itr.next();
                } else {
                    lockIndex = itr.next().index();
                }

                // Calculate the row and column of the slot based on its index
                int row = lockIndex / 9;
                int col = lockIndex % 9;

                // Now set the corresponding value in our Boolean[][]
                updatedLocks[row][col] = true;
            }

            // Update (overwrite) lockMapArray with our new data
            ServerLockedValues.lockedMapInit(uuid, updatedLocks);
        }
    }
    
    private static void updateData(PlayerDataPayload payload, ServerPlayNetworking.Context context) {
        // We want to directly update whatever data we have with the data in payload.data()

        // If on a dedicate server, update everything server-side
        if (context.server().isDedicatedServer()) {
            // Update server data for this player with the List<LockInstance> in payload.data().locks().
            ServerHelperMethods.updateServerLockData(UUID.fromString(payload.data().uuid()), payload.data().locks());
        }
        // Otherwise (on an integrated server) just update everything directly
        else {
            ClientHelperMethods.updateLockData(payload.data().locks());
        }
    }
}
