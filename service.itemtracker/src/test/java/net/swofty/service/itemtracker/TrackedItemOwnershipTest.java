package net.swofty.service.itemtracker;

import net.swofty.commons.TrackedItem;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrackedItemOwnershipTest {
    @Test
    void repeatedObservationPreservesFirstSeenAndRefreshesLastSeen() {
        UUID itemId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID profileId = UUID.randomUUID();
        long firstSeen = System.currentTimeMillis() - 10_000;
        TrackedItem item = trackedItem(itemId, playerId, profileId, firstSeen);

        item.addOrUpdateAttachedPlayer(playerId, profileId);

        assertEquals(1, item.getAttachedPlayers().size());
        assertEquals(firstSeen, item.getAttachedPlayers().getFirst().firstSeen());
        assertTrue(item.getAttachedPlayers().getFirst().lastSeen() > firstSeen);
    }

    @Test
    void ownerAndProfileTransitionsAppendLogsInOrder() {
        UUID itemId = UUID.randomUUID();
        UUID firstPlayerId = UUID.randomUUID();
        UUID firstProfileId = UUID.randomUUID();
        UUID secondProfileId = UUID.randomUUID();
        long firstSeen = System.currentTimeMillis() - 10_000;
        TrackedItem item = trackedItem(itemId, firstPlayerId, firstProfileId, firstSeen);

        item.addOrUpdateAttachedPlayer(firstPlayerId, secondProfileId);
        UUID secondPlayerId = UUID.randomUUID();
        UUID secondPlayerProfileId = UUID.randomUUID();
        item.addOrUpdateAttachedPlayer(secondPlayerId, secondPlayerProfileId);

        assertEquals(3, item.getAttachedPlayers().size());
        assertEquals(firstPlayerId, item.getAttachedPlayers().get(0).playerUUID());
        assertEquals(firstProfileId, item.getAttachedPlayers().get(0).playerProfileUUID());
        assertEquals(firstSeen, item.getAttachedPlayers().get(0).firstSeen());
        assertEquals(firstPlayerId, item.getAttachedPlayers().get(1).playerUUID());
        assertEquals(secondProfileId, item.getAttachedPlayers().get(1).playerProfileUUID());
        assertEquals(secondPlayerId, item.getAttachedPlayers().get(2).playerUUID());
        assertEquals(secondPlayerProfileId, item.getAttachedPlayers().get(2).playerProfileUUID());
    }

    @Test
    void newTrackedItemIncrementsTheExistingTypeCount() {
        UUID itemId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID profileId = UUID.randomUUID();

        TrackedItem item = TrackedItem.newTrackedItem(itemId, playerId, profileId, "TEST_ITEM", 24);

        assertEquals(25, item.getNumberMade());
        assertEquals(1, item.getAttachedPlayers().size());
        assertEquals(playerId, item.getAttachedPlayers().getFirst().playerUUID());
        assertEquals(profileId, item.getAttachedPlayers().getFirst().playerProfileUUID());
    }

    private static TrackedItem trackedItem(UUID itemId, UUID playerId, UUID profileId, long firstSeen) {
        return new TrackedItem(
                itemId,
                firstSeen,
                new ArrayList<>(List.of(new TrackedItem.PlayerOwnershipLog(playerId, profileId, firstSeen, firstSeen))),
                "TEST_ITEM",
                1
        );
    }
}
