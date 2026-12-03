package net.swofty.type.replayviewer.view;

import net.minestom.server.entity.Entity;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.swofty.type.generic.gui.inventory.ItemStacks;
import net.swofty.type.generic.gui.v2.Components;
import net.swofty.type.generic.gui.v2.StatefulView;
import net.swofty.type.generic.gui.v2.ViewConfiguration;
import net.swofty.type.generic.gui.v2.ViewLayout;
import net.swofty.type.generic.gui.v2.context.ViewContext;
import net.swofty.commons.text.Text;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.replayviewer.TypeReplayViewerLoader;
import net.swofty.type.replayviewer.entity.ReplayPlayerEntity;
import net.swofty.type.replayviewer.playback.ReplaySession;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

// TODO: use PaginatedView?
public class GUIPlayers implements StatefulView<GUIPlayers.State> {

    private static final int[] PLAYER_SLOTS = {
        10, 11, 12, 13, 14, 15, 16,
        19, 20, 21, 22, 23, 24, 25,
        28, 29, 30, 31, 32, 33, 34,
        37, 38, 39, 40, 41, 42, 43
    };

    public record State(int page) {
    }

    private record PlayerEntry(int entityId, ReplayPlayerEntity entity) {
    }

    @Override
    public State initialState() {
        return new State(0);
    }

    @Override
    public ViewConfiguration<State> configuration() {
        return ViewConfiguration.translatable("replays.players", InventoryType.CHEST_6_ROW);
    }

    @Override
    public void layout(ViewLayout<State> layout, State state, ViewContext ctx) {
        var sessionOpt = TypeReplayViewerLoader.getSession(ctx.player());
        if (sessionOpt.isEmpty()) {
            layout.slot(22, ItemStacks.item(
                Material.BARRIER,
                1,
                    Text.key("replays.no_replay_session_title"),
                    List.of(
                            Text.key("replays.no_replay_session_description"),
                            Text.key("replays.no_replay_session_description_line")
                    )
            ));
            Components.back(layout, 49, ctx);
            return;
        }

        ReplaySession replaySession = sessionOpt.get();
        List<PlayerEntry> players = collectPlayers(replaySession);

        int pageSize = PLAYER_SLOTS.length;
        int totalPages = Math.max(1, (players.size() + pageSize - 1) / pageSize);
        int currentPage = Math.min(state.page(), totalPages - 1);
        int startIndex = currentPage * pageSize;

        for (int i = 0; i < PLAYER_SLOTS.length; i++) {
            int slot = PLAYER_SLOTS[i];
            int index = startIndex + i;

            if (index >= players.size()) {
                layout.slot(slot, ItemStack.AIR.builder());
                continue;
            }

            PlayerEntry entry = players.get(index);
            ReplayPlayerEntity replayPlayer = entry.entity();
            Text playerName = replaySession.isAtlasMode()
                    ? getAtlasDisplayName(replaySession, replayPlayer)
                    : Text.key("replays.player_view_name", getDisplayName(replayPlayer));
            int health = Math.max(0, Math.round(replayPlayer.getHealth()));
            List<Text> playerLore = List.of(
                    Text.key("replays.health", health),
                    Text.empty(),
                    Text.key("replays.click_to_teleport"),
                    Text.key("replays.right_click_first_person")
            );

            ItemStack.Builder head = replayPlayer.getSkin() != null
                ? ItemStacks.head(
                replayPlayer.getSkin(),
                    playerName,
                    playerLore
            )
                : ItemStacks.item(
                Material.PLAYER_HEAD,
                1,
                    playerName,
                    playerLore
            );

            layout.slot(slot, head, (click, c) -> {
                if (click.click() instanceof Click.Right) {
                    replaySession.followEntity(c.player(), entry.entityId());
                    c.player().closeInventory();
                    return;
                }

                c.player().teleport(replayPlayer.getPosition());
            });
        }

        if (currentPage > 0) {
            layout.slot(45, ItemStacks.item(
                Material.ARROW,
                1,
                    Text.key("replays.previous_page"),
                    List.of(Text.key("replays.page", currentPage))
            ), (_, c) -> c.session(State.class).setState(new State(currentPage - 1)));
        }

        if (currentPage < totalPages - 1) {
            layout.slot(53, ItemStacks.item(
                Material.ARROW,
                1,
                    Text.key("replays.next_page"),
                    List.of(Text.key("replays.page", currentPage + 2))
            ), (_, c) -> c.session(State.class).setState(new State(currentPage + 1)));
        }

        Components.back(layout, 49, ctx);

        if (players.isEmpty()) {
            layout.slot(22, ItemStacks.item(
                Material.BARRIER,
                1,
                    Text.key("replays.no_players_title"),
                    List.of(Text.key("replays.no_players_description"))
            ));
        }
    }

    private static List<PlayerEntry> collectPlayers(ReplaySession session) {
        List<PlayerEntry> entries = new ArrayList<>();
        for (int entityId : session.getEntityManager().getEntityIds()) {
            Entity entity = session.getEntityManager().getEntity(entityId);
            if (entity instanceof ReplayPlayerEntity replayPlayerEntity) {
                entries.add(new PlayerEntry(entityId, replayPlayerEntity));
            }
        }

        entries.sort(Comparator.comparing(entry -> entry.entity().getPlayerName(), String.CASE_INSENSITIVE_ORDER));
        return entries;
    }

    private static Text getAtlasDisplayName(ReplaySession session, ReplayPlayerEntity replayPlayer) {
        String anonName = session.getDisplayUsername(replayPlayer.getActualUuid(), replayPlayer.getPlayerName());
        return session.isSuspect(replayPlayer.getActualUuid())
                ? Text.of("<c>{}", anonName)
                : Text.of("<7>{}", anonName);
    }

    private static Text getDisplayName(ReplayPlayerEntity replayPlayer) {
        try {
            return HypixelPlayer.getDisplayName(replayPlayer.getActualUuid());
        } catch (Exception ignored) {
            return Text.of("<7>{}", replayPlayer.getPlayerName());
        }
    }
}
