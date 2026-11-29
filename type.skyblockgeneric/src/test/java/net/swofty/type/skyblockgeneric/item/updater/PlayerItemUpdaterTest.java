package net.swofty.type.skyblockgeneric.item.updater;

import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.instance.Instance;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
import net.swofty.commons.skyblock.item.ItemType;
import net.swofty.commons.skyblock.item.attribute.ItemAttribute;
import net.swofty.type.generic.data.domain.PlayerDataService;
import net.swofty.type.generic.gui.inventory.ItemStacks;
import net.swofty.type.skyblockgeneric.data.SkyBlockDataHandler;
import net.swofty.type.skyblockgeneric.data.SkyBlockDomain;
import net.swofty.type.skyblockgeneric.item.ConfigurableSkyBlockItem;
import net.swofty.type.skyblockgeneric.item.SkyBlockItem;
import net.swofty.type.skyblockgeneric.item.components.LoreUpdateComponent;
import net.swofty.type.skyblockgeneric.item.handlers.lore.LoreConfig;
import net.swofty.type.skyblockgeneric.user.SkyBlockPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PlayerItemUpdaterTest {
    private TestPlayer player;
    private ConfigurableSkyBlockItem originalStick;

    @BeforeAll
    static void initialize() {
        MinecraftServer.init();
        if (ItemAttribute.getPossibleAttributes().isEmpty()) ItemAttribute.registerItemAttributes();
    }

    @BeforeEach
    void createPlayer() {
        player = new TestPlayer();
        originalStick = ConfigurableSkyBlockItem.getFromID(ItemType.STICK.name());
        PlayerDataService.store(SkyBlockDomain.KEY, player.getUuid(),
                SkyBlockDataHandler.initUserWithDefaultData(player.getUuid(), UUID.randomUUID()));
    }

    @AfterEach
    void cleanup() {
        PlayerItemOrigin.clearCache(player.getUuid());
        PlayerDataService.evict(SkyBlockDomain.KEY, player.getUuid());
        if (originalStick != null) originalStick.register();
        else new ConfigurableSkyBlockItem(ItemType.STICK.name(), Material.STICK, List.of(), Map.of()).register();
        player.remove();
    }

    @Test
    void unchangedItemsDoNotWriteBackToInventory() {
        ItemStack item = uneditable(Material.STONE);
        player.setItemInMainHand(item);
        player.handWrites = 0;

        PlayerItemUpdater.updatePlayer(player);
        PlayerItemUpdater.updatePlayer(player);

        assertEquals(0, player.handWrites);
        assertSame(item, player.getItemInMainHand());
        assertEquals(Material.STONE, PlayerItemOrigin.getFromCache(player.getUuid())
                .get(PlayerItemOrigin.MAIN_HAND).getMaterial());
    }

    @Test
    void emptySlotsReuseCachedAirItems() {
        PlayerItemUpdater.updatePlayer(player);
        SkyBlockItem air = PlayerItemOrigin.getFromCache(player.getUuid()).get(PlayerItemOrigin.HELMET);

        PlayerItemUpdater.updatePlayer(player);

        assertSame(air, PlayerItemOrigin.getFromCache(player.getUuid()).get(PlayerItemOrigin.HELMET));
    }

    @Test
    void dynamicLoreRefreshesWhenPlayerStateChanges() {
        AtomicInteger renders = dynamicStick();
        PlayerItemUpdater.updatePlayer(player);
        var firstLore = player.getItemInMainHand().get(DataComponents.LORE);
        player.handWrites = 0;

        PlayerItemUpdater.updatePlayer(player);
        assertEquals(0, player.handWrites);

        player.setMana(200);
        PlayerItemUpdater.updatePlayer(player);

        assertEquals(3, renders.get());
        assertEquals(1, player.handWrites);
        assertNotEquals(firstLore, player.getItemInMainHand().get(DataComponents.LORE));
    }

    @Test
    void dispatchesOneRefreshOnThePlayerScheduler() {
        AtomicInteger renders = dynamicStick();

        PlayerItemUpdater.scheduleUpdate(player);
        PlayerItemUpdater.scheduleUpdate(player);
        assertEquals(0, renders.get());

        player.scheduler().processTick();
        assertEquals(1, renders.get());

        PlayerItemUpdater.scheduleUpdate(player);
        player.scheduler().processTick();
        assertEquals(2, renders.get());
    }

    @Test
    void readsTheCurrentHeldItemWhenTheQueuedRefreshRuns() {
        player.setItemInMainHand(uneditable(Material.STONE));
        PlayerItemUpdater.scheduleUpdate(player);
        player.setHeldItemSlot((byte) 1);
        ItemStack replacement = uneditable(Material.DIRT);
        player.setItemInMainHand(replacement);
        player.handWrites = 0;

        player.scheduler().processTick();

        assertSame(replacement, player.getItemInMainHand());
        assertEquals(0, player.handWrites);
        assertEquals(Material.DIRT, PlayerItemOrigin.getFromCache(player.getUuid())
                .get(PlayerItemOrigin.MAIN_HAND).getMaterial());
    }

    @Test
    void skipsQueuedRefreshAfterDisconnect() {
        AtomicInteger renders = dynamicStick();
        PlayerItemUpdater.scheduleUpdate(player);
        player.online = false;
        PlayerItemOrigin.clearCache(player.getUuid());

        player.scheduler().processTick();

        assertEquals(0, renders.get());
        assertEquals(0, PlayerItemOrigin.getFromCache(player.getUuid()).cache().size());
    }

    @Test
    void skipsQueuedRefreshWhenProfileDataHasUnloaded() {
        AtomicInteger renders = dynamicStick();
        PlayerItemUpdater.scheduleUpdate(player);
        PlayerDataService.evict(SkyBlockDomain.KEY, player.getUuid());

        player.scheduler().processTick();

        assertEquals(0, renders.get());
    }

    @Test
    void openInventoriesKeepTheHeldItemUntouchedWhileArmorRefreshes() {
        AtomicInteger renders = dynamicStick();
        player.setHelmet(uneditable(Material.IRON_HELMET));
        ItemStack item = player.getItemInMainHand();
        player.openInventory(new Inventory(InventoryType.CHEST_1_ROW, "Shop"));
        player.handWrites = 0;

        PlayerItemUpdater.updatePlayer(player);

        assertEquals(0, renders.get());
        assertEquals(0, player.handWrites);
        assertSame(item, player.getItemInMainHand());
        assertEquals(Material.IRON_HELMET, PlayerItemOrigin.getFromCache(player.getUuid())
                .get(PlayerItemOrigin.HELMET).getMaterial());
    }

    private AtomicInteger dynamicStick() {
        AtomicInteger renders = new AtomicInteger();
        ConfigurableSkyBlockItem config = new ConfigurableSkyBlockItem(
                ItemType.STICK.name(), Material.STICK, List.of(), Map.of());
        config.addComponent(new LoreUpdateComponent(new LoreConfig((_, viewer) -> {
            renders.incrementAndGet();
            return List.of("Mana: " + viewer.getMana());
        }, null), true), true);
        config.register();
        player.setItemInMainHand(new SkyBlockItem(ItemType.STICK).getItemStack());
        return renders;
    }

    private static ItemStack uneditable(Material material) {
        return ItemStacks.notEditable(new SkyBlockItem(ItemType.get(material.key().value())).getItemStackBuilder()).build();
    }

    private static final class TestPlayer extends SkyBlockPlayer {
        private final Instance testInstance = MinecraftServer.getInstanceManager().createInstanceContainer();
        private boolean online = true;
        private int handWrites;

        private TestPlayer() {
            super(new GameProfile(UUID.randomUUID(), "ItemUpdateTest"), new PlayerConnection() {
                @Override
                public void sendPacket(SendablePacket packet) {
                }

                @Override
                public SocketAddress getRemoteAddress() {
                    return new InetSocketAddress(0);
                }
            });
        }

        @Override
        public Instance getInstance() {
            return testInstance;
        }

        @Override
        public boolean isOnline() {
            return online;
        }

        @Override
        public void setItemInMainHand(ItemStack itemStack) {
            handWrites++;
            super.setItemInMainHand(itemStack);
        }
    }
}
