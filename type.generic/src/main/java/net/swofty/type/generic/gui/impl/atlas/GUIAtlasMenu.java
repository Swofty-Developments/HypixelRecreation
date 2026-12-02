package net.swofty.type.generic.gui.impl.atlas;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.Material;
import net.swofty.commons.ServerType;
import net.swofty.commons.text.Text;
import net.swofty.type.generic.HypixelConst;
import net.swofty.type.generic.atlas.AtlasCase;
import net.swofty.type.generic.atlas.AtlasManager;
import net.swofty.type.generic.atlas.AtlasStats;
import net.swofty.type.generic.gui.inventory.ItemStacks;
import net.swofty.type.generic.gui.v2.DefaultState;
import net.swofty.type.generic.gui.v2.StatelessView;
import net.swofty.type.generic.gui.v2.ViewConfiguration;
import net.swofty.type.generic.gui.v2.ViewLayout;
import net.swofty.type.generic.gui.v2.context.ViewContext;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.generic.utility.ScheduleUtility;

import java.util.List;
import java.util.Map;

public class GUIAtlasMenu extends StatelessView {

    private final AtlasStats stats;
    private final Map<String, Long> gamesPlayed;

    private GUIAtlasMenu(AtlasStats stats, Map<String, Long> gamesPlayed) {
        this.stats = stats;
        this.gamesPlayed = gamesPlayed;
    }

    public static void open(HypixelPlayer player) {
        if (AtlasManager.openVerdictMenu(player)) return;
        AtlasManager.runAsync(player, () -> {
            AtlasManager.claimPendingRewards(player);
            AtlasStats stats = AtlasManager.getStats(player.getUuid());
            var games = Map.of(
                    "BEDWARS", AtlasManager.getGamesPlayed(player.getUuid(), "BEDWARS"),
                    "MURDER_MYSTERY", AtlasManager.getGamesPlayed(player.getUuid(), "MURDER_MYSTERY"));
            ScheduleUtility.nextTick(() -> {
                if (player.isOnline() && !AtlasManager.openVerdictMenu(player)) {
                    player.openView(new GUIAtlasMenu(stats, games));
                }
            });
        });
    }

    @Override
    public ViewConfiguration<DefaultState> configuration() {
        return ViewConfiguration.withText((_, _) -> Text.of("<8>Atlas"), InventoryType.CHEST_6_ROW);
    }

    @Override
    public void layout(ViewLayout<DefaultState> layout, DefaultState state, ViewContext ctx) {
        layout.slot(13, ItemStacks.item(
                Material.BOOK,
                Text.of("<a>Hypixel Atlas"),
                List.of(
                        Text.of("<7>Click on the icon for the game"),
                        Text.of("<7>you want to review replays for."),
                        Text.empty(),
                        Text.of("<e>Click to learn more!")
                )
        ), (_, c) -> {
            c.player().closeInventory();
            Component page = Component.text("Click below to open the link.\n\n", NamedTextColor.BLACK)
                    .append(Component.text("OPEN LINK", NamedTextColor.GOLD, TextDecoration.BOLD)
                            .clickEvent(ClickEvent.openUrl("https://hypixel.net/atlas")));
            c.player().openBook(Book.book(
                    Component.text("Hypixel Atlas"),
                    Component.text("Hypixel"),
                    List.of(page)
            ));
        });

        layout.slot(29, ItemStacks.item(Material.ENDER_EYE, Text.of("<a>SkyWars"),
                List.of(Text.of("<7>SkyWars replays are currently unavailable."))));
        addGameModeSlot(layout, ctx, 31, Material.RED_BED, "Bed Wars", "BEDWARS");
        addGameModeSlot(layout, ctx, 33, Material.BOW, "Murder Mystery", "MURDER_MYSTERY");

        String accuracyColor = stats.accuracyPercent() >= 80.0 ? "<a>"
                : (stats.accuracyPercent() >= 50.0 ? "<e>" : "<c>");
        Text accuracyLine = stats.totalReviews() >= 50
                ? Text.of("<7>Accuracy: " + accuracyColor + "{}%", String.format("%.1f", stats.accuracyPercent()))
                : Text.of("<7>Accuracy: <c>N/A");
        layout.slot(45, ItemStacks.item(
                Material.PAPER,
                Text.of("<a>Atlas Stats"),
                List.of(
                        Text.of("<7>Verdicts Submitted: <a>{}", stats.totalReviews()),
                        accuracyLine,
                        Text.empty(),
                        Text.of("<7>These stats may be cached for up to 15 minutes!")
                )
        ));

        layout.slot(49, ItemStacks.item(
                Material.BARRIER,
                Text.of("<c>Close"),
                List.of()
        ), (_, c) -> {
            c.player().closeInventory();
            if (isReplayViewerServer()) {
                c.player().sendToLastLobby();
            }
        });
    }

    private void addGameModeSlot(ViewLayout<DefaultState> layout,
                                        ViewContext ctx,
                                        int slot,
                                        Material icon,
                                        String title,
                                        String gameType) {
        var player = ctx.player();
        boolean hasLevel = AtlasManager.meetsRequirements(player);
        long played = gamesPlayed.get(gameType);
        boolean hasGames = player.getRank().isStaff() || played >= AtlasManager.MIN_GAMES_PLAYED;
        boolean unlocked = hasLevel && hasGames;
        int currentLevel = player.getExperienceHandler().getLevel();

        Text levelLine = hasLevel
                ? Text.of("<a>✔ <7>Hypixel Level " + AtlasManager.MIN_HYPIXEL_LEVEL)
                : Text.of("<c>✖ <7>Hypixel Level " + AtlasManager.MIN_HYPIXEL_LEVEL + " <8>(" + currentLevel + "/" + AtlasManager.MIN_HYPIXEL_LEVEL + ")");
        Text gamesLine = hasGames
                ? Text.of("<a>✔ <7>" + AtlasManager.MIN_GAMES_PLAYED + " Games Played")
                : Text.of("<c>✖ <7>" + AtlasManager.MIN_GAMES_PLAYED + " Games Played <8>(" + played + "/" + AtlasManager.MIN_GAMES_PLAYED + ")");
        Text statusLine = unlocked
                ? Text.of("<e>Click to play!")
                : Text.of("<c>You do not meet the requirements!");

        layout.slot(slot, ItemStacks.item(
                icon,
                Text.of("<a>" + title),
                List.of(
                        Text.of("<7>Help catch cheaters in " + title + "!"),
                        Text.empty(),
                        Text.of("<7>Requirements:"),
                        levelLine,
                        gamesLine,
                        Text.empty(),
                        statusLine
                )
        ), (_, c) -> {
            AtlasManager.runAsync(c.player(), () -> {
                if (!AtlasManager.meetsModeRequirements(c.player(), gameType)) {
                    c.player().sendMessage(Text.of("<c>You must be at least <6>Hypixel Level " + AtlasManager.MIN_HYPIXEL_LEVEL
                            + " <c>and have played <e>" + AtlasManager.MIN_GAMES_PLAYED + " <c>games in <e>"
                            + title + " <c>to use Atlas for this game!"));
                    return;
                }
                AtlasCase next = AtlasManager.findNextCase(c.player().getUuid(), gameType);
                ScheduleUtility.nextTick(c.player()::closeInventory);
                if (next == null) {
                    c.player().sendMessage(Text.of("<c>There are currently no pending Atlas cases for <e>{}<c>!", title));
                    return;
                }
                AtlasManager.sendToAtlasCase(c.player(), next);
            });
        });
    }

    private static boolean isReplayViewerServer() {
        return HypixelConst.getTypeLoader() != null
                && HypixelConst.getTypeLoader().getType() == ServerType.REPLAY_VIEWER;
    }
}
