package net.swofty.type.replayviewer.playback;

import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.block.Block;
import net.swofty.type.generic.HypixelConst;
import net.swofty.type.generic.gui.impl.atlas.GUIAtlasMenu;
import net.swofty.type.generic.gui.v2.ViewNavigator;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.generic.utility.ScheduleUtility;
import net.swofty.type.replayviewer.ReplayTablistModule;
import net.swofty.type.replayviewer.TypeReplayViewerLoader;
import org.jetbrains.annotations.Nullable;
import org.tinylog.Logger;

public final class AtlasLobbyPlatform {
    public static final Pos SPAWN_POS = new Pos(0.5, 65.0, 0.5, 0f, 0f);
    private static volatile InstanceContainer platformInstance;

    private AtlasLobbyPlatform() {
    }

    private static synchronized InstanceContainer getInstance() {
        if (platformInstance == null) {
            InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
            instance.setChunkSupplier(LightingChunk::new);
            instance.setTime(6000);
            instance.setGenerator(unit -> {
                var min = unit.absoluteStart();
                var max = unit.absoluteEnd();
                if (min.blockX() > 1 || max.blockX() <= -1 || min.blockZ() > 1 || max.blockZ() <= -1
                        || min.blockY() > 64 || max.blockY() <= 64) return;
                unit.modifier().fill(
                        new BlockVec(Math.max(-1, min.blockX()), 64, Math.max(-1, min.blockZ())),
                        new BlockVec(Math.min(2, max.blockX()), 65, Math.min(2, max.blockZ())),
                        Block.BEDROCK);
            });
            platformInstance = instance;
        }
        return platformInstance;
    }

    public static boolean isPlatformInstance(@Nullable Instance instance) {
        return instance != null && instance == platformInstance;
    }

    public static void moveToBedrockPlatform(HypixelPlayer player) {
        TypeReplayViewerLoader.getSession(player).ifPresent(session -> session.removeViewer(player));

        if (player.isSpectating()) {
            player.stopSpectating();
        }
        ViewNavigator.find(player).ifPresent(ViewNavigator::clear);
        player.getInventory().clear();
        player.clearEffects();
        player.sendActionBar(Component.empty());
        player.setGameMode(GameMode.ADVENTURE);
        player.setFlying(false);
        player.setAllowFlying(false);
        player.setRespawnPoint(SPAWN_POS);

        if (HypixelConst.getTypeLoader() != null && HypixelConst.getTypeLoader().getTablistManager() != null) {
            HypixelConst.getTypeLoader().getTablistManager().nullifyCache(player);
        }

        InstanceContainer platform = getInstance();
        var move = player.getInstance() == platform
                ? player.teleport(SPAWN_POS)
                : player.setInstance(platform, SPAWN_POS);
        move.whenComplete((_, failure) -> ScheduleUtility.nextTick(() -> {
            if (!player.isOnline()) return;
            if (failure != null) {
                Logger.warn(failure, "Could not move reviewer {} to the Atlas platform", player.getUuid());
                player.sendToLastLobby();
                return;
            }
            if (player.getInstance() == platform) {
                ReplayTablistModule.unlistRealPlayers(player);
                GUIAtlasMenu.open(player);
            }
        }));
    }
}
