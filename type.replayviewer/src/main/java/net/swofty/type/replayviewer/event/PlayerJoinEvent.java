package net.swofty.type.replayviewer.event;

import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.timer.TaskSchedule;
import net.swofty.commons.ServiceType;
import net.swofty.commons.protocol.objects.replay.ReplayLoadProtocolObject;
import net.swofty.commons.protocol.objects.replay.ReplayMapLoadProtocolObject;
import net.swofty.commons.replay.protocol.ReplayDataReader;
import net.swofty.commons.text.Text;
import net.swofty.proxyapi.ProxyService;
import net.swofty.type.game.replay.ReplayVersion;
import net.swofty.type.game.replay.api.ReplayGameMetadata;
import net.swofty.type.game.replay.api.ReplayViewerAdapter;
import net.swofty.type.game.replay.model.ReplayDescriptor;
import net.swofty.type.game.replay.model.ReplayGameMetadataEnvelope;
import net.swofty.type.game.replay.model.ReplayMetadata;
import net.swofty.type.game.replay.model.ReplayParticipant;
import net.swofty.type.generic.HypixelConst;
import net.swofty.type.generic.atlas.AtlasCase;
import net.swofty.type.generic.atlas.AtlasManager;
import net.swofty.type.generic.event.EventNodes;
import net.swofty.type.generic.event.HypixelEventClass;
import net.swofty.type.generic.event.phase.EventPhase;
import net.swofty.type.generic.event.phase.PhasedEvent;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.generic.utility.ScheduleUtility;
import net.swofty.type.replayviewer.TypeReplayViewerLoader;
import net.swofty.type.replayviewer.playback.MapDeserializer;
import net.swofty.type.replayviewer.playback.AtlasLobbyPlatform;
import net.swofty.type.generic.gui.impl.atlas.GUIAtlasMenu;
import net.swofty.type.replayviewer.playback.ReplaySession;
import net.swofty.type.replayviewer.playback.ReplayTimeline;
import net.swofty.type.replayviewer.redis.service.TypedViewReplayHandler;
import net.swofty.type.replayviewer.util.ReplayShareCodec;
import org.tinylog.Logger;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class PlayerJoinEvent implements HypixelEventClass {
    private static final Map<HypixelPlayer, InstanceContainer> loadingInstances = new ConcurrentHashMap<>();

    @PhasedEvent(node = EventNodes.ALL, phase = EventPhase.CONNECT)
    public void run(AsyncPlayerConfigurationEvent event) {
        HypixelPlayer player = (HypixelPlayer) event.getPlayer();

        var request = TypedViewReplayHandler.takeRequest(player.getUuid());
        event.setSpawningInstance(HypixelConst.getEmptyInstance());
        if (request == null) {
            player.sendToLastLobby();
            return;
        }

        UUID replayId;
        try {
            replayId = UUID.fromString(request.replayId());
        } catch (IllegalArgumentException e) {
            player.sendToLastLobby();
            return;
        }

        AtlasCase review = request.atlasCaseId() == null ? null
                : AtlasManager.getActiveReview(player.getUuid(), replayId, request.atlasCaseId());
        if (request.atlasCaseId() != null && review == null) {
            player.sendToLastLobby();
            return;
        }
        var existingSession = TypeReplayViewerLoader.findPublicSession(replayId);
        if (review == null && existingSession.isPresent()) {
            ReplaySession session = existingSession.get();
            event.setSpawningInstance(session.getInstance());

            Pos spawnPos = new Pos(session.getMetadata().descriptor().mapCenterX(), 100, session.getMetadata().descriptor().mapCenterZ());
            event.getPlayer().setRespawnPoint(spawnPos);

            ScheduleUtility.delay(() -> {
                if (player.isOnline() && player.getInstance() == session.getInstance()) session.addViewer(player);
            }, 1);
            return;
        }

        player.setRespawnPoint(new Pos(0, 100, 0));
        startReplayLoad(player, replayId, review, request.shareCode());
    }

    public static void openReplayForOnlinePlayer(HypixelPlayer player, AtlasCase review) {
        if (player.isOnline()) startReplayLoad(player, review.replayId(), review, null);
    }

    public static void cancelReplayLoad(HypixelPlayer player) {
        loadingInstances.remove(player);
    }

    private static void startReplayLoad(HypixelPlayer player, UUID replayId, AtlasCase review, String shareCode) {
        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.setChunkSupplier(LightingChunk::new);
        loadingInstances.put(player, instance);
        Thread.startVirtualThread(() -> loadReplay(player, replayId, instance, review, shareCode));
    }

    private static void loadReplay(HypixelPlayer player, UUID replayId, InstanceContainer instance,
                                   AtlasCase review, String shareCode) {
        try {
            ProxyService replayService = new ProxyService(ServiceType.REPLAY);
            var request = new ReplayLoadProtocolObject.LoadRequest(replayId);

            ReplayLoadProtocolObject.LoadResponse response = replayService
                .<ReplayLoadProtocolObject.LoadRequest, ReplayLoadProtocolObject.LoadResponse>handleRequest(request)
                .orTimeout(15, TimeUnit.SECONDS).join();

            if (!response.success()) {
                Logger.error("Response failed: " + response.errorMessage());
                failReplayLoad(player, instance, Text.key("replays.replay_load_failed"));
                return;
            }

            if (response.metadata() == null) {
                Logger.error("Response is missing metadata.");
                failReplayLoad(player, instance, Text.key("replays.replay_incomplete"));
                return;
            }

            var protocolMetadata = response.metadata();
            var protocolDescriptor = protocolMetadata.descriptor();
            if (protocolDescriptor.formatVersion() != ReplayVersion.CURRENT_VERSION) {
                failReplayLoad(player, instance, Text.key("replays.replay_unsupported_format"));
                Logger.warn("Rejected replay {} with format version {}", replayId, protocolDescriptor.formatVersion());
                return;
            }
            ReplayViewerAdapter<?, ?> adapter = TypeReplayViewerLoader.getReplayAdapters().require(protocolDescriptor.gameType());
            if (adapter.metadataSchemaVersion() != protocolMetadata.gameMetadata().schemaVersion()) {
                throw new IllegalArgumentException("Unsupported " + protocolDescriptor.gameType() + " replay metadata schema: "
                        + protocolMetadata.gameMetadata().schemaVersion());
            }
            ReplayGameMetadata gameMetadata;
            try (ReplayDataReader reader = new ReplayDataReader(protocolMetadata.gameMetadata().payload())) {
                gameMetadata = adapter.readMetadata(reader);
                if (reader.available() != 0) throw new IllegalArgumentException("Trailing replay metadata payload");
            }
            ReplayDescriptor descriptor = new ReplayDescriptor(
                    protocolDescriptor.replayId(), protocolDescriptor.gameId(), protocolDescriptor.gameType(), protocolDescriptor.serverType(),
                    protocolDescriptor.serverId(), protocolDescriptor.mapName(), protocolDescriptor.mapHash(), protocolDescriptor.mapCenterX(),
                    protocolDescriptor.mapCenterZ(), protocolDescriptor.formatVersion(), protocolDescriptor.startTime(), protocolDescriptor.endTime(),
                    protocolDescriptor.durationTicks(), protocolDescriptor.dataSize());
            var participants = protocolMetadata.participants().stream().map(value -> new ReplayParticipant(
                    value.uuid(), value.entityId(), value.username(), value.textureValue(), value.textureSignature(),
                    value.displayNameJson(), value.prefixJson(), value.suffixJson())).toList();
            if (review != null && participants.stream().noneMatch(participant -> review.suspectUuid().equals(participant.uuid()))) {
                failReplayLoad(player, instance, Text.of("<c>The suspect is missing from this replay."));
                return;
            }
            ReplayMetadata metadata = new ReplayMetadata(descriptor, participants,
                    new ReplayGameMetadataEnvelope(protocolMetadata.gameMetadata().gameType(),
                            protocolMetadata.gameMetadata().schemaVersion(), protocolMetadata.gameMetadata().payload()));
            ReplayTimeline timeline = new ReplayTimeline();
            timeline.load(response.chunks(), descriptor.durationTicks());

            loadMapData(descriptor.mapHash(), instance, player).orTimeout(30, TimeUnit.SECONDS).join();

            // Determine spawn position - use share code if available
            Pos spawnPos;
            int startTick = 0;

            if (shareCode != null) {
                ReplayShareCodec.ShareData shareData = ReplayShareCodec.decode(
                    shareCode,
                        descriptor.mapCenterX(),
                        descriptor.mapCenterZ()
                );
                if (shareData != null) {
                    spawnPos = shareData.position();
                    startTick = Math.min(shareData.tick(), Math.max(0, descriptor.durationTicks() - 1));
                    sendPlayerMessage(player, Text.key("replays.shared_position_restored"));
                } else {
                    spawnPos = new Pos(descriptor.mapCenterX(), 100, descriptor.mapCenterZ());
                    sendPlayerMessage(player, Text.key("replays.invalid_share_code"));
                }
            } else {
                spawnPos = new Pos(descriptor.mapCenterX(), 100, descriptor.mapCenterZ());
            }

            if (review != null && AtlasManager.getActiveReview(player.getUuid(), replayId, review.caseId()) == null) {
                loadingInstances.remove(player, instance);
                scheduleInstanceCleanup(instance);
                return;
            }
            Pos replaySpawn = spawnPos;
            int replayTick = startTick;
            ScheduleUtility.nextTick(() -> initializeReplay(
                    player, instance, metadata, gameMetadata, adapter, timeline, replaySpawn, replayTick, review));
        } catch (Exception e) {
            Logger.error(e, "Failed to load replay {}", replayId);
            failReplayLoad(player, instance, Text.key("replays.replay_corrupt"));
        }
    }

    private static void initializeReplay(
            HypixelPlayer player,
            InstanceContainer instance,
            ReplayMetadata metadata,
            ReplayGameMetadata gameMetadata,
            ReplayViewerAdapter<?, ?> adapter,
            ReplayTimeline timeline,
            Pos spawnPos,
            int startTick,
            AtlasCase review
    ) {
        if (!player.isOnline() || loadingInstances.get(player) != instance) {
            loadingInstances.remove(player, instance);
            scheduleInstanceCleanup(instance);
            return;
        }

        ReplaySession session;
        try {
            player.setRespawnPoint(spawnPos);
            session = new ReplaySession(metadata, gameMetadata, adapter, instance, timeline, review);
        } catch (Exception exception) {
            Logger.error(exception, "Failed to initialize replay {}", metadata.descriptor().replayId());
            failReplayLoadOnServer(player, instance, Text.key("replays.replay_corrupt"));
            return;
        }

        try {
            player.setInstance(instance, spawnPos).whenComplete((ignored, throwable) ->
                    ScheduleUtility.nextTick(() -> {
                        if (throwable != null) {
                            Logger.error(throwable, "Failed to move player into replay {}", session.getReplayId());
                            abortSession(player, session);
                            failReplayLoadOnServer(player, instance, Text.key("replays.replay_corrupt"));
                            return;
                        }
                        if (!player.isOnline() || loadingInstances.get(player) != instance) {
                            loadingInstances.remove(player, instance);
                            abortSession(player, session);
                            scheduleInstanceCleanup(instance);
                            return;
                        }
                        try {
                            session.addViewer(player);
                            if (startTick > 0) session.seekTo(startTick);
                            session.play();
                            loadingInstances.remove(player, instance);
                        } catch (Exception exception) {
                            Logger.error(exception, "Failed to start replay {} for {}", session.getReplayId(), player.getUsername());
                            abortSession(player, session);
                            failReplayLoadOnServer(player, instance, Text.key("replays.replay_corrupt"));
                        }
                    }));
        } catch (Exception exception) {
            Logger.error(exception, "Failed to move player into replay {}", session.getReplayId());
            abortSession(player, session);
            failReplayLoadOnServer(player, instance, Text.key("replays.replay_corrupt"));
        }
    }

    private static void abortSession(HypixelPlayer player, ReplaySession session) {
        if (session.getViewers().contains(player)) session.removeViewer(player);
        else session.stop();
    }

    private static CompletableFuture<Void> loadMapData(String mapHash, InstanceContainer instance, HypixelPlayer player) {
        if (mapHash == null || mapHash.isEmpty()) {
            Logger.warn("No map hash provided, skipping map load");
            return CompletableFuture.completedFuture(null);
        }

        try {
            ProxyService replayService = new ProxyService(ServiceType.REPLAY);
            var request = new ReplayMapLoadProtocolObject.MapLoadRequest(mapHash);

            ReplayMapLoadProtocolObject.MapLoadResponse response = replayService
                .<ReplayMapLoadProtocolObject.MapLoadRequest, ReplayMapLoadProtocolObject.MapLoadResponse>handleRequest(request)
                .orTimeout(15, TimeUnit.SECONDS).join();

            if (!response.success() || !response.found()) {
                Logger.warn("Map {} not found in replay service", mapHash);
                sendPlayerMessage(player, Text.key("replays.map_unavailable"));
                return CompletableFuture.completedFuture(null);
            }

            if (response.compressedData() == null || response.compressedData().length == 0) {
                Logger.warn("Map {} has no data", mapHash);
                return CompletableFuture.completedFuture(null);
            }

            // Deserialize and apply map
            return MapDeserializer.loadMap(instance, response.compressedData())
                    .whenComplete((ignored, throwable) -> {
                        if (throwable != null) {
                            Logger.error(throwable, "Failed to load map");
                        } else {
                            Logger.info("Loaded map {} ({} bytes)", mapHash, response.compressedData().length);
                        }
                    });
        } catch (Exception e) {
            Logger.error(e, "Failed to load map {}", mapHash);
            sendPlayerMessage(player, Text.key("replays.map_load_failed", String.valueOf(e.getMessage())));
            return CompletableFuture.failedFuture(e);
        }
    }

    private static void failReplayLoad(HypixelPlayer player, InstanceContainer instance, Text message) {
        ScheduleUtility.nextTick(() -> failReplayLoadOnServer(player, instance, message));
    }

    private static void failReplayLoadOnServer(HypixelPlayer player, InstanceContainer instance, Text message) {
        if (loadingInstances.remove(player, instance) && player.isOnline()) {
            player.sendMessage(message);
            if (AtlasLobbyPlatform.isPlatformInstance(player.getInstance())) {
                GUIAtlasMenu.open(player);
            } else if (TypeReplayViewerLoader.getSession(player).isEmpty()) {
                player.sendToLastLobby();
            }
        }
        scheduleInstanceCleanup(instance);
    }

    private static void sendPlayerMessage(HypixelPlayer player, Text message) {
        ScheduleUtility.nextTick(() -> {
            if (player.isOnline()) player.sendMessage(message);
        });
    }

    private static void scheduleInstanceCleanup(InstanceContainer instance) {
        ScheduleUtility.delay(() -> cleanupInstance(instance, 0), TaskSchedule.seconds(1));
    }

    private static void cleanupInstance(InstanceContainer instance, int attempt) {
        if (instance.getPlayers().isEmpty()) {
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
            return;
        }
        if (attempt >= 20) {
            Logger.warn("Could not clean up replay instance after failure; players are still present");
            return;
        }
        ScheduleUtility.delay(() -> cleanupInstance(instance, attempt + 1), TaskSchedule.seconds(1));
    }
}
