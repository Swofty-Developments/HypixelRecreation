package net.swofty.type.skyblockgeneric.entity;

import net.minestom.server.MinecraftServer;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.utils.time.TimeUnit;
import net.minestom.server.tag.Tag;
import net.swofty.commons.skyblock.item.attribute.ItemAttribute;
import net.swofty.type.skyblockgeneric.item.SkyBlockItem;
import net.swofty.type.skyblockgeneric.user.SkyBlockPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DroppedItemEntityImplTest {
    private SkyBlockPlayer player;

    @BeforeAll
    static void initialize() {
        MinecraftServer.init();
        if (ItemAttribute.getPossibleAttributes().isEmpty()) ItemAttribute.registerItemAttributes();
    }

    @BeforeEach
    void createPlayer() {
        player = new SkyBlockPlayer(new GameProfile(UUID.randomUUID(), "DropTest"), new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {
            }

            @Override
            public SocketAddress getRemoteAddress() {
                return new InetSocketAddress(0);
            }
        });
    }

    @AfterEach
    void cleanup() {
        DroppedItemEntityImpl.clearDroppedItems(player);
        player.remove();
    }

    @Test
    void removingTheLastItemReleasesThePlayerEntry() {
        DroppedItemEntityImpl item = drop();

        item.remove();
        item.remove();

        assertTrue(item.isRemoved());
        assertFalse(DroppedItemEntityImpl.getDroppedItems().containsKey(player));
    }

    @Test
    void removingAnItemKeepsOtherLiveDropsTracked() {
        DroppedItemEntityImpl first = drop();
        DroppedItemEntityImpl second = drop();

        first.remove();

        assertEquals(List.of(second), DroppedItemEntityImpl.getDroppedItems().get(player));
        assertFalse(second.isRemoved());
    }

    @Test
    void evictsTheOldestDropAtTheExistingLimit() {
        List<DroppedItemEntityImpl> items = new ArrayList<>();
        for (int i = 0; i < 52; i++) items.add(drop());

        assertTrue(items.getFirst().isRemoved());
        assertFalse(items.get(1).isRemoved());
        assertEquals(items.subList(1, 52), DroppedItemEntityImpl.getDroppedItems().get(player));
    }

    @Test
    void supportsRemovingDropsWhileIteratingForPickup() {
        drop();
        drop();
        drop();

        assertDoesNotThrow(() -> DroppedItemEntityImpl.getDroppedItems().get(player)
                .forEach(DroppedItemEntityImpl::remove));

        assertFalse(DroppedItemEntityImpl.getDroppedItems().containsKey(player));
    }

    @Test
    void disconnectCleanupRemovesAllRemainingEntities() {
        List<DroppedItemEntityImpl> items = List.of(drop(), drop(), drop());

        DroppedItemEntityImpl.clearDroppedItems(player);
        DroppedItemEntityImpl.clearDroppedItems(player);

        assertTrue(items.stream().allMatch(DroppedItemEntityImpl::isRemoved));
        assertFalse(DroppedItemEntityImpl.getDroppedItems().containsKey(player));
    }

    @Test
    void scheduledDespawnAlsoClearsTracking() {
        DroppedItemEntityImpl item = drop();
        item.scheduleRemove(1, TimeUnit.SERVER_TICK);

        item.scheduler().processTick();

        assertTrue(item.isRemoved());
        assertFalse(DroppedItemEntityImpl.getDroppedItems().containsKey(player));
    }

    private DroppedItemEntityImpl drop() {
        SkyBlockItem item = new SkyBlockItem(Material.STONE) {
            @Override
            public ItemStack getItemStack() {
                return super.getItemStack().withTag(Tag.Boolean("uneditable"), true);
            }
        };
        return new DroppedItemEntityImpl(item, player);
    }
}
