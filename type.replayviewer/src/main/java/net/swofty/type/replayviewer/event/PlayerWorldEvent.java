package net.swofty.type.replayviewer.event;

import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.swofty.type.generic.event.EventNodes;
import net.swofty.type.generic.event.phase.PhasedEvent;
import net.swofty.type.generic.event.HypixelEventClass;
import net.swofty.type.replayviewer.playback.AtlasLobbyPlatform;

public class PlayerWorldEvent implements HypixelEventClass {

    @PhasedEvent(node = EventNodes.PLAYER, requireDataLoaded = false)
    public void onBlockBreak(PlayerBlockBreakEvent event) {
        event.setCancelled(true);
    }

    @PhasedEvent(node = EventNodes.PLAYER, requireDataLoaded = false)
    public void onBlockPlace(PlayerBlockPlaceEvent event) {
        event.setCancelled(true);
    }

    @PhasedEvent(node = EventNodes.PLAYER, requireDataLoaded = false)
    public void onMove(PlayerMoveEvent event) {
        if (AtlasLobbyPlatform.isPlatformInstance(event.getPlayer().getInstance())
                && event.getNewPosition().y() < 55.0) {
            event.setNewPosition(AtlasLobbyPlatform.SPAWN_POS);
        }
    }

}
