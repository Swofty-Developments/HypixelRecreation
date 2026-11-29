package net.swofty.type.generic.entity.npc;

import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.VillagerProfession;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.swofty.type.generic.entity.hologram.PlayerHolograms;
import net.swofty.type.generic.entity.npc.configuration.AnimalConfiguration;
import net.swofty.type.generic.entity.npc.configuration.HumanConfiguration;
import net.swofty.type.generic.entity.npc.configuration.NPCConfiguration;
import net.swofty.type.generic.entity.npc.configuration.VillagerConfiguration;
import net.swofty.type.generic.entity.npc.impl.NPCAnimalEntityImpl;
import net.swofty.type.generic.entity.npc.impl.NPCEntityImpl;
import net.swofty.type.generic.entity.npc.impl.NPCViewable;
import net.swofty.type.generic.entity.npc.impl.NPCVillagerEntityImpl;
import net.swofty.type.generic.event.custom.NPCInteractEvent;
import net.swofty.type.generic.user.HypixelPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class HypixelNPCPerformanceTest {
    private final List<Instance> instances = new ArrayList<>();
    private final List<TestPlayer> players = new ArrayList<>();
    private final List<HypixelNPC> npcs = new ArrayList<>();

    @BeforeAll
    static void initialize() {
        MinecraftServer.init();
    }

    @AfterEach
    void cleanup() {
        players.forEach(HypixelNPC::removeDialogueCache);
        npcs.forEach(HypixelNPC::unregister);
        players.forEach(HypixelPlayer::remove);
        instances.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
    }

    @Test
    void skipsOtherInstancesBeforeEvaluatingVisibilityOrPresentation() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(instance(), Pos.ZERO);
        HypixelNPC npc = npc(config);

        HypixelNPC.updateForPlayer(player);

        assertNull(cache(player).get(npc));
        assertEquals(0, config.visibilityChecks);
        assertEquals(0, config.poseUpdates);
        assertEquals(0, config.hologramUpdates);
    }

    @Test
    void spawnsAllNpcTypesAndTheirHologramsInThePlayerSpecificInstance() {
        TestPlayer player = player(instance());
        Instance defaultInstance = instance();
        for (EntityType type : List.of(EntityType.PIG, EntityType.VILLAGER, EntityType.MANNEQUIN)) {
            TestConfiguration config = new TestConfiguration(defaultInstance, Pos.ZERO);
            config.instance = player.getInstance();
            HypixelNPC npc = npc(config, type);

            HypixelNPC.updateForPlayer(player);
            HypixelNPC.updateForPlayer(player);

            Entity entity = cache(player).get(npc);
            assertNotNull(entity);
            assertSame(player.getInstance(), entity.getInstance());
            assertSame(player.getInstance(), hologram(entity).getInstance());
            assertTrue(((NPCViewable) entity).getInRangeOf().contains(player));
        }
    }

    @Test
    void removesCachedEntitiesAndHologramsWhenThePlayerLeavesTheInstance() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), Pos.ZERO);
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        NPCAnimalEntityImpl entity = (NPCAnimalEntityImpl) cache(player).get(npc);
        int checks = config.visibilityChecks;

        player.instance = instance();
        HypixelNPC.updateForPlayer(player);

        assertNull(cache(player).get(npc));
        assertTrue(entity.isRemoved());
        assertFalse(PlayerHolograms.externalPlayerHolograms.containsKey(entity.getHolo()));
        assertEquals(checks, config.visibilityChecks);
    }

    @Test
    void followsDynamicInstanceChangesWithoutKeepingStaleEntities() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), Pos.ZERO);
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        Entity original = cache(player).get(npc);

        config.instance = instance();
        HypixelNPC.updateForPlayer(player);
        assertTrue(original.isRemoved());
        assertNull(cache(player).get(npc));

        player.instance = config.instance;
        HypixelNPC.updateForPlayer(player);
        Entity replacement = cache(player).get(npc);
        assertNotNull(replacement);
        assertNotSame(original, replacement);
        assertSame(config.instance, replacement.getInstance());
    }

    @Test
    void defersDistantPresentationAndRefreshesItBeforeThePlayerReturns() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), new Pos(100, 0, 0));
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        NPCAnimalEntityImpl entity = (NPCAnimalEntityImpl) cache(player).get(npc);
        int hologramUpdates = config.hologramUpdates;
        config.pose = EntityPose.SNEAKING;
        config.hologram = "Changed";

        HypixelNPC.updateForPlayer(player);
        HypixelNPC.updateForPlayer(player);
        assertEquals(1, config.poseUpdates);
        assertEquals(hologramUpdates, config.hologramUpdates);
        assertFalse(entity.getInRangeOf().contains(player));

        player.refreshPosition(new Pos(100, 0, 0));
        HypixelNPC.updateForPlayer(player);
        assertEquals(EntityPose.SNEAKING, entity.getPose());
        assertEquals(2, config.poseUpdates);
        assertArrayEquals(new String[]{"Changed"}, entity.getHolograms());
        assertTrue(entity.getInRangeOf().contains(player));
    }

    @Test
    void preservesTheInclusiveSpawnBoundaryAndViewerTransitions() {
        TestPlayer player = player(instance());
        player.refreshPosition(new Pos(48, 0, 0));
        TestConfiguration config = new TestConfiguration(player.getInstance(), Pos.ZERO);
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        HypixelNPC.updateForPlayer(player);
        NPCViewable entity = (NPCViewable) cache(player).get(npc);
        assertEquals(List.of(player), entity.getInRangeOf());

        player.refreshPosition(new Pos(48.01, 0, 0));
        HypixelNPC.updateForPlayer(player);
        int poseUpdates = config.poseUpdates;
        HypixelNPC.updateForPlayer(player);
        assertTrue(entity.getInRangeOf().isEmpty());
        assertEquals(poseUpdates, config.poseUpdates);

        player.refreshPosition(new Pos(48, 0, 0));
        HypixelNPC.updateForPlayer(player);
        HypixelNPC.updateForPlayer(player);
        assertEquals(List.of(player), entity.getInRangeOf());
    }

    @Test
    void reevaluatesVisibilityAndCleansUpEvenWhenTheNpcIsDistant() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), new Pos(100, 0, 0));
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        Entity original = cache(player).get(npc);

        config.visible = false;
        HypixelNPC.updateForPlayer(player);
        assertTrue(original.isRemoved());
        assertNull(cache(player).get(npc));
        HypixelNPC.updateForPlayer(player);
        assertNull(cache(player).get(npc));

        config.visible = true;
        HypixelNPC.updateForPlayer(player);
        assertNotNull(cache(player).get(npc));
    }

    @Test
    void updatesHologramsWhenAWalkedEntityIsNearItsPlayer() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), new Pos(100, 0, 0));
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        NPCAnimalEntityImpl entity = (NPCAnimalEntityImpl) cache(player).get(npc);

        entity.refreshPosition(new Pos(1, 0, 0));
        HypixelNPC.updateForPlayer(player);

        assertEquals(2, config.poseUpdates);
        assertEquals(1, entity.getHolo().getPos().x());
        assertEquals(1, PlayerHolograms.externalPlayerHolograms.get(entity.getHolo()).getFirst().getPosition().x());
    }

    @Test
    void keepsDistantMovementActiveAndItsHologramInSync() {
        InstanceContainer instance = instance();
        instance.setGenerator(unit -> unit.modifier().fillHeight(-1, 0, Block.STONE));
        TestPlayer player = player(instance);
        TestConfiguration config = new TestConfiguration(instance, new Pos(100, 0, 0));
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        NPCAnimalEntityImpl entity = (NPCAnimalEntityImpl) cache(player).get(npc);
        var movement = npc.walkPath(player, new Pos(105, 0, 0));
        assertTrue(entity.getMovementController().isMoving());

        entity.refreshPosition(new Pos(101, 0, 0));
        HypixelNPC.updateForPlayer(player);

        assertFalse(movement.isDone());
        assertTrue(entity.getMovementController().isMoving());
        assertEquals(2, config.poseUpdates);
        assertEquals(101, entity.getHolo().getPos().x());
    }

    @Test
    void movesAHumanAndItsHologramBeforeLeavingTheVisibleRange() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), Pos.ZERO);
        HypixelNPC npc = npc(config, EntityType.MANNEQUIN);
        HypixelNPC.updateForPlayer(player);
        HypixelNPC.updateForPlayer(player);
        NPCEntityImpl entity = (NPCEntityImpl) cache(player).get(npc);

        config.position = new Pos(100, 0, 0);
        HypixelNPC.updateForPlayer(player);

        assertEquals(config.position.asVec(), entity.getPosition().asVec());
        assertEquals(100, entity.getHolo().getPos().x());
        assertFalse(entity.getInRangeOf().contains(player));
        int updates = config.poseUpdates;
        HypixelNPC.updateForPlayer(player);
        assertEquals(updates, config.poseUpdates);
    }

    @Test
    void cachesTheAppliedHumanSkinAndSupportsRevertingIt() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), Pos.ZERO);
        HypixelNPC npc = npc(config, EntityType.MANNEQUIN);
        HypixelNPC.updateForPlayer(player);
        NPCEntityImpl entity = (NPCEntityImpl) cache(player).get(npc);
        MannequinMeta meta = (MannequinMeta) entity.getEntityMeta();
        var original = meta.getProfile();

        config.texture = "changed-texture";
        config.signature = "changed-signature";
        HypixelNPC.updateForPlayer(player);
        var changed = meta.getProfile();
        assertNotEquals(original, changed);
        assertEquals(config.texture, entity.getSkinTexture());
        assertEquals(config.signature, entity.getSkinSignature());
        HypixelNPC.updateForPlayer(player);
        assertSame(changed, meta.getProfile());

        config.texture = "texture";
        config.signature = "signature";
        HypixelNPC.updateForPlayer(player);
        assertEquals(original, meta.getProfile());
    }

    @Test
    void appliesDynamicHumanHologramVisibilityWhenReturningToRange() {
        TestPlayer player = player(instance());
        TestConfiguration config = new TestConfiguration(player.getInstance(), new Pos(100, 0, 0));
        HypixelNPC npc = npc(config, EntityType.MANNEQUIN);
        HypixelNPC.updateForPlayer(player);
        NPCEntityImpl entity = (NPCEntityImpl) cache(player).get(npc);
        config.displayHolograms = false;

        player.refreshPosition(new Pos(100, 0, 0));
        HypixelNPC.updateForPlayer(player);
        assertFalse(PlayerHolograms.externalPlayerHolograms.containsKey(entity.getHolo()));

        config.displayHolograms = true;
        config.hologram = "Returned";
        HypixelNPC.updateForPlayer(player);
        assertTrue(PlayerHolograms.externalPlayerHolograms.containsKey(entity.getHolo()));
        assertArrayEquals(new String[]{"Returned"}, entity.getHolograms());
    }

    @Test
    void preservesLookDistanceResetAndSpectatorBehavior() {
        TestPlayer player = player(instance());
        player.refreshPosition(new Pos(3, 0, 4));
        TestConfiguration config = new TestConfiguration(player.getInstance(), new Pos(0, 0, 0, 90, 10));
        config.looking = true;
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(player);
        HypixelNPC.updateForPlayer(player);
        Entity entity = cache(player).get(npc);
        assertNotEquals(config.position.yaw(), entity.getPosition().yaw());

        player.refreshPosition(new Pos(3, 0, 4.01));
        HypixelNPC.updateForPlayer(player);
        assertEquals(config.position.yaw(), entity.getPosition().yaw());
        assertEquals(config.position.pitch(), entity.getPosition().pitch());
        assertFalse(cache(player).stopLookingAtPlayer(npc));

        player.setGameMode(GameMode.SPECTATOR);
        player.refreshPosition(new Pos(3, 0, 4));
        HypixelNPC.updateForPlayer(player);
        assertEquals(config.position.yaw(), entity.getPosition().yaw());
        assertFalse(cache(player).stopLookingAtPlayer(npc));

        player.setGameMode(GameMode.SURVIVAL);
        HypixelNPC.updateForPlayer(player);
        player.refreshPosition(new Pos(49, 0, 0));
        HypixelNPC.updateForPlayer(player);
        assertEquals(config.position.yaw(), entity.getPosition().yaw());
        assertFalse(cache(player).stopLookingAtPlayer(npc));
    }

    @Test
    void preservesPerPlayerEntitiesAndDialogueWhileOutOfRange() {
        Instance instance = instance();
        TestPlayer first = player(instance);
        TestPlayer second = player(instance);
        TestConfiguration config = new TestConfiguration(instance, Pos.ZERO);
        HypixelNPC npc = npc(config);
        HypixelNPC.updateForPlayer(first);
        HypixelNPC.updateForPlayer(second);
        assertNotSame(cache(first).get(npc), cache(second).get(npc));
        var dialogue = npc.setDialogue(first, "test");

        first.refreshPosition(new Pos(100, 0, 0));
        HypixelNPC.updateForPlayer(first);
        HypixelNPC.updateForPlayer(first);

        assertTrue(npc.isInDialogue(first));
        assertFalse(npc.isInDialogue(second));
        assertFalse(dialogue.isDone());
        HypixelNPC.removeDialogueCache(first);
        assertTrue(dialogue.isDone());
        assertNotNull(cache(second).get(npc));
    }

    private InstanceContainer instance() {
        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instances.add(instance);
        return instance;
    }

    private TestPlayer player(Instance instance) {
        TestPlayer player = new TestPlayer(instance);
        players.add(player);
        return player;
    }

    private HypixelNPC npc(TestConfiguration config) {
        return npc(config, EntityType.PIG);
    }

    private HypixelNPC npc(TestConfiguration config, EntityType type) {
        NPCConfiguration configuration = config;
        if (type == EntityType.MANNEQUIN) {
            configuration = new HumanConfiguration() {
                @Override public String texture(HypixelPlayer player) { return config.texture; }
                @Override public String signature(HypixelPlayer player) { return config.signature; }
                @Override public Pos position(HypixelPlayer player) { return config.position(player); }
                @Override public String[] holograms(HypixelPlayer player) { return config.holograms(player); }
                @Override public Instance instance() { return config.instance(); }
                @Override public Instance instance(HypixelPlayer player) { return config.instance(player); }
                @Override public EntityPose pose(HypixelPlayer player) { return config.pose(player); }
                @Override public boolean shouldDisplayHolograms(HypixelPlayer player) { return config.displayHolograms; }
            };
        } else if (type == EntityType.VILLAGER) {
            configuration = new VillagerConfiguration() {
                @Override public VillagerProfession profession() { return VillagerProfession.NONE; }
                @Override public Pos position(HypixelPlayer player) { return config.position(player); }
                @Override public String[] holograms(HypixelPlayer player) { return config.holograms(player); }
                @Override public Instance instance() { return config.instance(); }
                @Override public Instance instance(HypixelPlayer player) { return config.instance(player); }
                @Override public EntityPose pose(HypixelPlayer player) { return config.pose(player); }
            };
        }
        HypixelNPC npc = new HypixelNPC(configuration) {
            @Override
            public void onClick(NPCInteractEvent event) {
            }

            @Override
            protected DialogueSet[] dialogues(HypixelPlayer player) {
                return new DialogueSet[]{DialogueSet.builder().key("test").lines("First", "Second").build()};
            }
        };
        npcs.add(npc);
        npc.register();
        return npc;
    }

    private static HypixelNPC.PlayerNPCCache cache(HypixelPlayer player) {
        HypixelNPC.PlayerNPCCache cache = HypixelNPC.getPerPlayerNPCs().get(player.getUuid());
        assertNotNull(cache);
        return cache;
    }

    private static PlayerHolograms.ExternalPlayerHologram hologram(Entity entity) {
        return switch (entity) {
            case NPCAnimalEntityImpl animal -> animal.getHolo();
            case NPCVillagerEntityImpl villager -> villager.getHolo();
            case NPCEntityImpl human -> human.getHolo();
            default -> throw new AssertionError("Unexpected NPC type");
        };
    }

    private static final class TestConfiguration extends AnimalConfiguration {
        private final Instance defaultInstance;
        private Instance instance;
        private Pos position;
        private boolean visible = true;
        private boolean looking;
        private boolean displayHolograms = true;
        private EntityPose pose = EntityPose.STANDING;
        private String hologram = "NPC";
        private String texture = "texture";
        private String signature = "signature";
        private int visibilityChecks;
        private int poseUpdates;
        private int hologramUpdates;

        private TestConfiguration(Instance instance, Pos position) {
            this.defaultInstance = instance;
            this.instance = instance;
            this.position = position;
        }

        @Override public EntityType entityType() { return EntityType.PIG; }
        @Override public Pos position(HypixelPlayer player) { return position; }
        @Override public Instance instance() { return defaultInstance; }
        @Override public Instance instance(HypixelPlayer player) { return instance; }
        @Override public boolean looking(HypixelPlayer player) { return looking; }

        @Override
        public boolean visible(HypixelPlayer player) {
            visibilityChecks++;
            return visible;
        }

        @Override
        public String[] holograms(HypixelPlayer player) {
            hologramUpdates++;
            return new String[]{hologram};
        }

        @Override
        public EntityPose pose(HypixelPlayer player) {
            poseUpdates++;
            return pose;
        }
    }

    private static final class TestPlayer extends HypixelPlayer {
        private Instance instance;

        private TestPlayer(Instance instance) {
            super(new PlayerConnection() {
                @Override
                public void sendPacket(SendablePacket packet) {
                }

                @Override
                public SocketAddress getRemoteAddress() {
                    return new InetSocketAddress(0);
                }
            }, new GameProfile(UUID.randomUUID(), "NPCTest"));
            this.instance = instance;
            setInstance(instance, Pos.ZERO).join();
        }

        @Override
        public Instance getInstance() {
            return instance;
        }
    }
}
