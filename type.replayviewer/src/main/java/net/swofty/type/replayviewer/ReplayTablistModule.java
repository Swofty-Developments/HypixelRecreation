package net.swofty.type.replayviewer;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.PlayerInfoUpdatePacket;
import net.swofty.commons.text.Text;
import net.swofty.type.game.replay.model.ReplayEntityState;
import net.swofty.type.game.replay.model.ReplayParticipant;
import net.swofty.type.game.replay.model.ReplayTeam;
import net.swofty.type.generic.HypixelGenericLoader;
import net.swofty.type.generic.tab.CustomTablistSkin;
import net.swofty.type.generic.tab.TablistModule;
import net.swofty.type.generic.tab.TablistSkin;
import net.swofty.type.generic.tab.TablistSkinRegistry;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.replayviewer.playback.AtlasLobbyPlatform;
import net.swofty.type.replayviewer.playback.ReplaySession;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ReplayTablistModule extends TablistModule {
    public static void unlistRealPlayers(Player viewer) {
        for (HypixelPlayer loaded : HypixelGenericLoader.getLoadedPlayers()) {
            viewer.sendPacket(new PlayerInfoUpdatePacket(
                    PlayerInfoUpdatePacket.Action.UPDATE_LISTED,
                    new PlayerInfoUpdatePacket.Entry(
                            loaded.getUuid(),
                            loaded.getUsername(),
                            List.of(),
                            false,
                            0,
                            loaded.getGameMode(),
                            null,
                            null,
                            0,
                            false
                    )
            ));
        }
    }

    @Override
    public List<TablistEntry> getEntries(HypixelPlayer player) {
        unlistRealPlayers(player);
        List<TablistEntry> entries = new ArrayList<>();
        var playerSkin = player.getSkin();
        TablistSkin viewerSkin = (playerSkin != null && playerSkin.textures() != null && !playerSkin.textures().isEmpty())
                ? new CustomTablistSkin(playerSkin.textures(), playerSkin.signature())
                : new CustomTablistSkin("", "");
        entries.add(new TablistEntry(
                Text.of("<7>[Viewer] {}", player.getUsername()),
                viewerSkin));

        TypeReplayViewerLoader.getSession(player).ifPresentOrElse(
                session -> addReplayParticipants(entries, session, player),
                () -> {
                    if (!AtlasLobbyPlatform.isPlatformInstance(player.getInstance())) {
                        entries.add(new TablistEntry(Text.key("replays.loading"), TablistSkinRegistry.ORANGE));
                    }
                }
        );

        return entries;
    }

    private static void addReplayParticipants(List<TablistEntry> entries, ReplaySession session, HypixelPlayer viewer) {
        if (session.isAtlasMode()) {
            for (ReplayParticipant participant : session.getParticipants()) {
                boolean suspect = session.isSuspect(participant.uuid());
                entries.add(new TablistEntry(Text.of(suspect ? "<c>{}" : "<7>{}", participant.username()),
                        getSkin(participant)));
            }
            return;
        }
        Map<String, ReplayTeam> teamsById = new HashMap<>();
        Map<UUID, ReplayTeam> teamsByMember = new HashMap<>();
        for (ReplayTeam team : session.getReplayTeams()) {
            teamsById.put(team.id(), team);
            for (UUID member : team.initialMembers()) {
                teamsByMember.put(member, team);
            }
        }

        for (ReplayEntityState state : session.getEntityStore().states().values()) {
            if (state.player() == null) continue;
            UUID participantUuid = state.player().participantUuid();
            ReplayTeam team = teamsById.get(state.player().teamId());
            if (team == null) {
                teamsByMember.remove(participantUuid);
            } else {
                teamsByMember.put(participantUuid, team);
            }
        }

        for (ReplayParticipant participant : session.getParticipants()) {
            if (participant.uuid().equals(viewer.getUuid())) continue;
            ReplayTeam team = teamsByMember.get(participant.uuid());
            TextColor color = team == null ? NamedTextColor.GRAY : TextColor.color(team.color());
            entries.add(new TablistEntry(
                    Text.of("<color:{}>{}", color, participant.username()),
                    getSkin(participant)));
        }
    }

    private static TablistSkin getSkin(ReplayParticipant participant) {
        if (participant.textureValue() == null || participant.textureValue().isEmpty()) {
            return TablistSkinRegistry.GRAY;
        }
        return new CustomTablistSkin(participant.textureValue(), participant.textureSignature());
    }
}
