package net.swofty.type.generic.tab;

import lombok.Getter;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.PlayerInfoRemovePacket;
import net.minestom.server.network.packet.server.play.PlayerInfoUpdatePacket;
import net.minestom.server.network.packet.server.play.TeamsPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.swofty.commons.text.Text;
import net.swofty.type.generic.user.HypixelPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.IntStream;

import static net.minestom.server.network.packet.server.play.PlayerInfoUpdatePacket.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class TablistManagerTest {
    private final TestManager manager = new TestManager();
    private final MutableModule module = new MutableModule();
    private final List<TestPlayer> players = new ArrayList<>();
    private TestPlayer player;

    @BeforeAll
    static void initialize() {
        MinecraftServer.init();
    }

    @BeforeEach
    void setup() {
        player = player();
        manager.modules = List.of(module);
    }

    @AfterEach
    void cleanup() {
        players.forEach(manager::deleteTablistEntries);
        players.forEach(HypixelPlayer::remove);
    }

    @Test
    void batchesInitialEntriesWithTheExistingSlotIdentityAndTeams() {
        module.entries = List.of(entry("First"), entry("Second"));

        manager.updateForPlayer(player);

        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertEquals(EnumSet.of(ADD_PLAYER, UPDATE_DISPLAY_NAME, UPDATE_LISTED), update.actions());
        assertEquals(List.of(slot(player, 0), slot(player, 1)), ids(update));
        assertEquals(List.of("tab0", "tab1"), update.entries().stream().map(PlayerInfoUpdatePacket.Entry::username).toList());
        assertEquals(List.of(Component.text("First"), Component.text("Second")), names(update));
        for (PlayerInfoUpdatePacket.Entry entry : update.entries()) {
            assertTrue(entry.listed());
            assertEquals(GameMode.CREATIVE, entry.gameMode());
            assertEquals(0, entry.latency());
            assertEquals(List.of(new PlayerInfoUpdatePacket.Property("textures", "texture", "signature")), entry.properties());
        }
        List<TeamsPacket> teams = packets(player, TeamsPacket.class);
        assertEquals(List.of("TAB000", "TAB001"), teams.stream().map(TeamsPacket::teamName).toList());
        assertEquals(List.of("tab0"), ((TeamsPacket.CreateTeamAction) teams.getFirst().action()).entities());
        assertTrue(packets(player, PlayerInfoRemovePacket.class).isEmpty());
    }

    @Test
    void unchangedValuesSendNothingEvenWithNewEntryAndSkinObjects() {
        module.entries = List.of(entry("First"), entry("Second"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(entry("First"), entry("Second"));

        manager.updateForPlayer(player);

        assertTrue(player.packets.isEmpty());
        assertEquals(2, module.calls);
    }

    @Test
    void batchesOnlyChangedNamesWithoutReplacingProfiles() {
        module.entries = List.of(entry("First"), entry("Stable"), entry("Third"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(entry("Changed first"), entry("Stable"), entry("Changed third"));

        manager.updateForPlayer(player);

        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertEquals(EnumSet.of(UPDATE_DISPLAY_NAME), update.actions());
        assertEquals(List.of(slot(player, 0), slot(player, 2)), ids(update));
        assertEquals(List.of(Component.text("Changed first"), Component.text("Changed third")), names(update));
        assertEquals(1, player.packets.size());
    }

    @Test
    void skinChangesReplaceOnlyTheAffectedProfileBeforeAddingItAgain() {
        module.entries = List.of(entry("First"), entry("Stable"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(new TablistModule.TablistEntry(Text.literal("First"),
                new CustomTablistSkin("new-texture", "signature")), entry("Stable"));

        manager.updateForPlayer(player);

        assertEquals(List.of(slot(player, 0)), only(player, PlayerInfoRemovePacket.class).uuids());
        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertTrue(update.actions().contains(ADD_PLAYER));
        assertEquals(List.of(slot(player, 0)), ids(update));
        assertEquals("new-texture", update.entries().getFirst().properties().getFirst().value());
        assertInstanceOf(PlayerInfoRemovePacket.class, player.packets.getFirst());
        assertEquals(2, player.packets.size());
        player.packets.clear();
        manager.updateForPlayer(player);
        assertTrue(player.packets.isEmpty());
    }

    @Test
    void signatureChangesAlsoReplaceTheProfile() {
        module.entries = List.of(entry("First"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(new TablistModule.TablistEntry(Text.literal("First"),
                new CustomTablistSkin("texture", "new-signature")));

        manager.updateForPlayer(player);

        assertEquals(List.of(slot(player, 0)), only(player, PlayerInfoRemovePacket.class).uuids());
        assertEquals("new-signature", only(player, PlayerInfoUpdatePacket.class)
                .entries().getFirst().properties().getFirst().signature());
    }

    @Test
    void batchesSkinAndTextChangesSeparately() {
        module.entries = List.of(entry("First"), entry("Second"), entry("Stable"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(new TablistModule.TablistEntry(Text.literal("Changed first"),
                new CustomTablistSkin("new-texture", null)), entry("Changed second"), entry("Stable"));

        manager.updateForPlayer(player);

        List<PlayerInfoUpdatePacket> updates = packets(player, PlayerInfoUpdatePacket.class);
        assertEquals(2, updates.size());
        assertTrue(updates.getFirst().actions().contains(ADD_PLAYER));
        assertEquals(List.of(slot(player, 0)), ids(updates.getFirst()));
        assertEquals(EnumSet.of(UPDATE_DISPLAY_NAME), updates.getLast().actions());
        assertEquals(List.of(slot(player, 1)), ids(updates.getLast()));
        assertEquals(3, player.packets.size());
    }

    @Test
    void growingTheListAddsOnlyTheNewSlots() {
        module.entries = List.of(entry("First"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(entry("First"), entry("Second"), entry("Third"));

        manager.updateForPlayer(player);

        assertEquals(List.of(slot(player, 1), slot(player, 2)), ids(only(player, PlayerInfoUpdatePacket.class)));
        assertEquals(List.of("TAB001", "TAB002"), packets(player, TeamsPacket.class).stream()
                .map(TeamsPacket::teamName).toList());
        assertTrue(packets(player, PlayerInfoRemovePacket.class).isEmpty());
    }

    @Test
    void shrinkingAndEmptyingTheListRemovesOnlyMissingSlots() {
        module.entries = List.of(entry("First"), entry("Second"), entry("Third"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(entry("First"));

        manager.updateForPlayer(player);

        assertEquals(List.of(slot(player, 1), slot(player, 2)), only(player, PlayerInfoRemovePacket.class).uuids());
        assertEquals(1, player.packets.size());
        player.packets.clear();
        module.entries = List.of();
        manager.updateForPlayer(player);
        assertEquals(List.of(slot(player, 0)), only(player, PlayerInfoRemovePacket.class).uuids());
        player.packets.clear();
        manager.updateForPlayer(player);
        assertTrue(player.packets.isEmpty());
    }

    @Test
    void reorderingContentKeepsSlotOrderingAndIdentity() {
        module.entries = List.of(entry("First"), entry("Second"));
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(entry("Second"), entry("First"));

        manager.updateForPlayer(player);

        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertEquals(EnumSet.of(UPDATE_DISPLAY_NAME), update.actions());
        assertEquals(List.of(slot(player, 0), slot(player, 1)), ids(update));
        assertEquals(List.of(Component.text("Second"), Component.text("First")), names(update));
        assertEquals(1, player.packets.size());
    }

    @Test
    void moduleChangesShiftContentAndRemoveObsoleteSlots() {
        MutableModule other = new MutableModule();
        module.entries = List.of(entry("First"));
        other.entries = List.of(entry("Second"));
        manager.modules = List.of(module, other);
        manager.updateForPlayer(player);
        player.packets.clear();
        manager.modules = List.of(other);

        manager.updateForPlayer(player);

        assertEquals(List.of(slot(player, 1)), only(player, PlayerInfoRemovePacket.class).uuids());
        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertEquals(List.of(slot(player, 0)), ids(update));
        assertEquals(List.of(Component.text("Second")), names(update));
        assertEquals(EnumSet.of(UPDATE_DISPLAY_NAME), update.actions());
    }

    @Test
    void localeChangesRefreshTranslatedNamesWithoutResendingSkins() {
        module.entries = List.of(new TablistModule.TablistEntry(Text.key("tablist.module.players", 4),
                new CustomTablistSkin("texture", "signature")));
        player.setLocale(Locale.US);
        manager.updateForPlayer(player);
        player.packets.clear();
        player.setLocale(Locale.FRENCH);

        manager.updateForPlayer(player);

        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertEquals(EnumSet.of(UPDATE_DISPLAY_NAME), update.actions());
        assertEquals(List.of(slot(player, 0)), ids(update));
        assertEquals(1, player.packets.size());
        player.packets.clear();
        manager.updateForPlayer(player);
        assertTrue(player.packets.isEmpty());
    }

    @Test
    void contextValuesStillRenderForEachPlayer() {
        module.entries = List.of(new TablistModule.TablistEntry(Text.component(
                Component.translatable(Text.CONTEXT_KEY_PREFIX + "player")),
                new CustomTablistSkin("texture", "signature")));

        manager.updateForPlayer(player);

        assertEquals(Component.text(player.getUsername()), only(player, PlayerInfoUpdatePacket.class)
                .entries().getFirst().displayName());
    }

    @Test
    void playersHaveIndependentIdentityAndRefreshState() {
        TestPlayer other = player();
        module.entries = List.of(entry("First"));
        manager.updateForPlayer(player);
        manager.updateForPlayer(other);
        assertNotEquals(ids(only(player, PlayerInfoUpdatePacket.class)), ids(only(other, PlayerInfoUpdatePacket.class)));
        other.packets.clear();
        manager.nullifyCache(player);

        manager.updateForPlayer(other);

        assertTrue(other.packets.isEmpty());
    }

    @Test
    void nullifyingTheCacheSendsASnapshotAndReusesExistingTeamsOnRebuild() {
        module.entries = List.of(entry("First"), entry("Second"));
        manager.updateForPlayer(player);
        player.packets.clear();

        manager.nullifyCache(player);
        PlayerInfoRemovePacket remove = only(player, PlayerInfoRemovePacket.class);
        assertEquals(List.of(slot(player, 0), slot(player, 1)), remove.uuids());
        player.packets.clear();
        manager.nullifyCache(player);
        assertTrue(player.packets.isEmpty());
        manager.updateForPlayer(player);

        assertTrue(only(player, PlayerInfoUpdatePacket.class).actions().contains(ADD_PLAYER));
        assertEquals(1, player.packets.size());
        assertEquals(List.of(slot(player, 0), slot(player, 1)), remove.uuids());
    }

    @Test
    void disconnectCleanupDropsBothEntriesAndTeamState() {
        module.entries = List.of(entry("First"));
        manager.updateForPlayer(player);
        player.packets.clear();
        manager.deleteTablistEntries(player);
        manager.deleteTablistEntries(player);
        assertTrue(player.packets.isEmpty());

        manager.updateForPlayer(player);

        assertEquals(1, packets(player, TeamsPacket.class).size());
        assertTrue(only(player, PlayerInfoUpdatePacket.class).actions().contains(ADD_PLAYER));
    }

    @Test
    void aFailingModuleDoesNotPreventOtherModulesFromRefreshing() {
        MutableModule other = new MutableModule();
        module.entries = List.of(entry("First"));
        other.entries = List.of(entry("Second"));
        manager.modules = List.of(module, other);
        manager.updateForPlayer(player);
        player.packets.clear();
        module.fail = true;

        manager.updateForPlayer(player);

        assertEquals(List.of(Component.text("Second")), names(only(player, PlayerInfoUpdatePacket.class)));
        assertEquals(List.of(slot(player, 1)), only(player, PlayerInfoRemovePacket.class).uuids());
        player.packets.clear();
        module.fail = false;
        manager.updateForPlayer(player);
        assertTrue(packets(player, PlayerInfoRemovePacket.class).isEmpty());
        assertEquals(2, packets(player, PlayerInfoUpdatePacket.class).size());
    }

    @Test
    void failedEntriesKeepTheExistingSlotProgressionAndAllowRecovery() {
        MutableModule other = new MutableModule();
        module.entries = List.of(entry("First"), entry("Middle"), entry("Third"));
        other.entries = List.of(entry("Last"));
        manager.modules = List.of(module, other);
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of(entry("First"), new TablistModule.TablistEntry(Text.empty(), null));

        manager.updateForPlayer(player);

        assertEquals(List.of(slot(player, 1), slot(player, 3)), only(player, PlayerInfoRemovePacket.class).uuids());
        assertEquals(List.of(slot(player, 2)), ids(only(player, PlayerInfoUpdatePacket.class)));
        assertEquals(List.of(Component.text("Last")), names(only(player, PlayerInfoUpdatePacket.class)));
        player.packets.clear();
        module.entries = List.of(entry("First"), entry("Middle"), entry("Third"));
        manager.updateForPlayer(player);
        assertTrue(packets(player, TeamsPacket.class).isEmpty());
        assertEquals(List.of(slot(player, 1), slot(player, 3)), ids(packets(player, PlayerInfoUpdatePacket.class).getFirst()));
    }

    @Test
    void stableEightySlotRefreshSendsNothingAndOneChangedNameOmitsProfileProperties() {
        module.entries = IntStream.range(0, 80).mapToObj(i -> entry("Line " + i)).toList();
        manager.updateForPlayer(player);
        PlayerInfoUpdatePacket initial = only(player, PlayerInfoUpdatePacket.class);
        player.packets.clear();
        manager.updateForPlayer(player);
        assertTrue(player.packets.isEmpty());
        module.entries = new ArrayList<>(module.entries);
        module.entries.set(40, entry("Changed line"));

        manager.updateForPlayer(player);

        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertEquals(List.of(slot(player, 40)), ids(update));
        assertEquals(1, player.packets.size());
        byte[] changedBytes = NetworkBuffer.makeArray(PlayerInfoUpdatePacket.SERIALIZER, update);
        byte[] initialBytes = NetworkBuffer.makeArray(PlayerInfoUpdatePacket.SERIALIZER, initial);
        assertFalse(new String(changedBytes, StandardCharsets.ISO_8859_1).contains("signature"));
        assertFalse(new String(changedBytes, StandardCharsets.ISO_8859_1).contains("texture"));
        assertTrue(changedBytes.length < initialBytes.length);
    }

    @Test
    void contextChangesRefreshAStableEntryWithoutReplacingItsProfile() {
        module.entries = List.of(new TablistModule.TablistEntry(Text.component(
                Component.translatable(Text.CONTEXT_KEY_PREFIX + "rank")),
                new CustomTablistSkin("texture", "signature")));
        manager.updateForPlayer(player);
        player.packets.clear();
        player.rankPrefix = Component.text("Changed rank");

        manager.updateForPlayer(player);

        PlayerInfoUpdatePacket update = only(player, PlayerInfoUpdatePacket.class);
        assertEquals(EnumSet.of(UPDATE_DISPLAY_NAME), update.actions());
        assertEquals(List.of(Component.text("Changed rank")), names(update));
        assertEquals(1, player.packets.size());
    }

    @Test
    void largeListsRespectPacketEntryLimitsForAddsUpdatesRemovalsAndResets() {
        int count = PlayerInfoUpdatePacket.MAX_ENTRIES + 1;
        module.entries = IntStream.range(0, count).mapToObj(i -> entry("Line " + i)).toList();
        manager.updateForPlayer(player);
        List<PlayerInfoUpdatePacket> added = packets(player, PlayerInfoUpdatePacket.class);
        assertEquals(List.of(PlayerInfoUpdatePacket.MAX_ENTRIES, 1), added.stream().map(p -> p.entries().size()).toList());
        added.forEach(packet -> assertDoesNotThrow(() -> NetworkBuffer.makeArray(PlayerInfoUpdatePacket.SERIALIZER, packet)));
        player.packets.clear();
        module.entries = IntStream.range(0, count).mapToObj(i -> entry("Changed line " + i)).toList();

        manager.updateForPlayer(player);

        List<PlayerInfoUpdatePacket> updated = packets(player, PlayerInfoUpdatePacket.class);
        assertEquals(List.of(PlayerInfoUpdatePacket.MAX_ENTRIES, 1), updated.stream().map(p -> p.entries().size()).toList());
        assertTrue(updated.stream().allMatch(p -> p.actions().equals(EnumSet.of(UPDATE_DISPLAY_NAME))));
        updated.forEach(packet -> assertDoesNotThrow(() -> NetworkBuffer.makeArray(PlayerInfoUpdatePacket.SERIALIZER, packet)));
        player.packets.clear();
        manager.nullifyCache(player);
        assertEquals(List.of(PlayerInfoRemovePacket.MAX_ENTRIES, 1), packets(player, PlayerInfoRemovePacket.class)
                .stream().map(p -> p.uuids().size()).toList());
        player.packets.clear();
        manager.updateForPlayer(player);
        player.packets.clear();
        module.entries = List.of();
        manager.updateForPlayer(player);
        List<PlayerInfoRemovePacket> removed = packets(player, PlayerInfoRemovePacket.class);
        assertEquals(List.of(PlayerInfoRemovePacket.MAX_ENTRIES, 1), removed.stream().map(p -> p.uuids().size()).toList());
        removed.forEach(packet -> assertDoesNotThrow(() -> NetworkBuffer.makeArray(PlayerInfoRemovePacket.SERIALIZER, packet)));
    }

    private TestPlayer player() {
        TestPlayer player = new TestPlayer();
        player.packets.clear();
        players.add(player);
        return player;
    }

    private static TablistModule.TablistEntry entry(String text) {
        return new TablistModule.TablistEntry(Text.literal(text), new CustomTablistSkin("texture", "signature"));
    }

    private static UUID slot(HypixelPlayer player, int slot) {
        return UUID.nameUUIDFromBytes((player.getUuid() + "#tab#" + slot).getBytes(StandardCharsets.UTF_8));
    }

    private static List<UUID> ids(PlayerInfoUpdatePacket packet) {
        return packet.entries().stream().map(PlayerInfoUpdatePacket.Entry::uuid).toList();
    }

    private static List<Component> names(PlayerInfoUpdatePacket packet) {
        return packet.entries().stream().map(PlayerInfoUpdatePacket.Entry::displayName).toList();
    }

    private static <T> List<T> packets(TestPlayer player, Class<T> type) {
        return player.packets.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static <T> T only(TestPlayer player, Class<T> type) {
        List<T> packets = packets(player, type);
        assertEquals(1, packets.size(), () -> "Expected one " + type.getSimpleName() + ": " + player.packets);
        return packets.getFirst();
    }

    @Getter
    private static final class TestManager extends TablistManager {
        private List<TablistModule> modules;
    }

    private static final class MutableModule extends TablistModule {
        private List<TablistEntry> entries = List.of();
        private int calls;
        private boolean fail;

        @Override
        public List<TablistEntry> getEntries(HypixelPlayer player) {
            calls++;
            if (fail) throw new IllegalStateException("Test module failure");
            return entries;
        }
    }

    private static final class TestPlayer extends HypixelPlayer {
        private final List<SendablePacket> packets;
        private Component rankPrefix = Component.text("Rank");

        private TestPlayer() {
            this(new RecordingConnection());
        }

        private TestPlayer(RecordingConnection connection) {
            super(connection, new GameProfile(UUID.randomUUID(), "TabTest"));
            packets = connection.packets;
        }

        @Override
        public Component getRankPrefix() {
            return rankPrefix;
        }
    }

    private static final class RecordingConnection extends PlayerConnection {
        private final List<SendablePacket> packets = new ArrayList<>();

        @Override
        public void sendPacket(SendablePacket packet) {
            packets.add(packet);
        }

        @Override
        public SocketAddress getRemoteAddress() {
            return new InetSocketAddress(0);
        }
    }
}
