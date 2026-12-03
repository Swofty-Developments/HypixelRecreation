package net.swofty.type.replayviewer.view;

import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.Material;
import net.swofty.commons.text.Text;
import net.swofty.type.generic.atlas.AtlasManager;
import net.swofty.type.generic.gui.inventory.ItemStacks;
import net.swofty.type.generic.gui.v2.StatefulView;
import net.swofty.type.generic.gui.v2.ViewConfiguration;
import net.swofty.type.generic.gui.v2.ViewLayout;
import net.swofty.type.generic.gui.v2.context.ViewContext;
import net.swofty.type.replayviewer.TypeReplayViewerLoader;
import net.swofty.type.replayviewer.entity.ReplayPlayerEntity;
import net.swofty.type.replayviewer.playback.ReplaySession;

import java.util.List;

public class GUIReportPlayer implements StatefulView<GUIReportPlayer.State> {

    public record State(ReplayPlayerEntity entity) {
    }

    @Override
    public State initialState() {
        return new State(null);
    }

    @Override
    public ViewConfiguration<State> configuration() {
        return ViewConfiguration.withText((state, ctx) -> {
            String targetName = resolveDisplayName(state, ctx);
            return Text.of("<8>Report " + targetName);
        }, InventoryType.CHEST_4_ROW);
    }

    @Override
    public void layout(ViewLayout<State> layout, State state, ViewContext ctx) {
        var sessionOpt = TypeReplayViewerLoader.getSession(ctx.player());
        if (sessionOpt.isEmpty() || state.entity == null) {
            ctx.player().closeInventory();
            return;
        }

        ReplaySession replaySession = sessionOpt.get();
        ReplayPlayerEntity replayPlayer = state.entity;
        String displayTarget = resolveDisplayName(state, ctx);

        addReportOption(layout, replaySession, replayPlayer, displayTarget, 11, "Cheating");
        addReportOption(layout, replaySession, replayPlayer, displayTarget, 13, "Cross Teaming");
        addReportOption(layout, replaySession, replayPlayer, displayTarget, 15, "Boosting");

        layout.slot(31, ItemStacks.item(
                Material.ARROW,
                1,
                Text.of("<a>Go Back"),
                List.of(Text.of("<7>To " + displayTarget))
        ), (_, c) -> c.backOrClose());
    }

    private static void addReportOption(ViewLayout<State> layout,
                                        ReplaySession replaySession,
                                        ReplayPlayerEntity replayPlayer,
                                        String displayTarget,
                                        int slot,
                                        String reason) {
        layout.slot(slot, ItemStacks.item(
                Material.ANVIL,
                1,
                Text.of("<a>" + reason),
                List.of(
                        Text.of("<7>Report this player for " + reason + "."),
                        Text.empty(),
                        Text.of("<e>Click to report!")
                )
        ), (_, c) -> {
            if (replaySession.isAtlasMode()
                    || TypeReplayViewerLoader.getSession(c.player()).orElse(null) != replaySession) return;
            AtlasManager.runAsync(c.player(), () -> {
                AtlasManager.createCase(replaySession.getReplayId(), replayPlayer.getActualUuid(),
                        replayPlayer.getPlayerName(), reason, replaySession.getMetadata().descriptor().gameType());
                c.player().sendMessage(Text.of("<a>Thank you for your report against {}! This replay will be submitted along with the report.",
                        displayTarget));
            });
            c.player().closeInventory();
        });
    }

    private static String resolveDisplayName(State state, ViewContext ctx) {
        if (state == null || state.entity == null) {
            return "Player";
        }
        var sessionOpt = TypeReplayViewerLoader.getSession(ctx.player());
        if (sessionOpt.isPresent() && sessionOpt.get().isAtlasMode()) {
            return sessionOpt.get().getDisplayUsername(state.entity.getActualUuid(), state.entity.getPlayerName());
        }
        return state.entity.getPlayerName();
    }
}
