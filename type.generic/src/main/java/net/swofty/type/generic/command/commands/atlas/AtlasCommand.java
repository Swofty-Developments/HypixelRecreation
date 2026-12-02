package net.swofty.type.generic.command.commands.atlas;

import net.minestom.server.command.builder.arguments.ArgumentType;
import net.swofty.commons.punishment.template.BanType;
import net.swofty.commons.text.Text;
import net.swofty.type.generic.atlas.AtlasCase;
import net.swofty.type.generic.atlas.AtlasManager;
import net.swofty.type.generic.atlas.AtlasPunishmentHelper;
import net.swofty.type.generic.atlas.AtlasStats;
import net.swofty.type.generic.atlas.AtlasVerdict;
import net.swofty.type.generic.command.CommandParameters;
import net.swofty.type.generic.command.HypixelCommand;
import net.swofty.type.generic.gui.impl.atlas.GUIAtlasMenu;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.generic.user.categories.Rank;

import java.util.UUID;

@CommandParameters(
        description = "Open Hypixel Atlas to review reported player replays",
        usage = "/atlas [bedwars|skywars|murdermystery|stats|verdict|list|review|resolve|accept|deny|history|create]",
        permission = Rank.DEFAULT,
        allowsConsole = false,
        labels = "atlas"
)
public class AtlasCommand extends HypixelCommand {

    @Override
    public void registerUsage(MinestomCommand command) {
        command.setDefaultExecutor((sender, _) -> GUIAtlasMenu.open((HypixelPlayer) sender));

        var modeArg = ArgumentType.String("mode");
        command.addSyntax((sender, context) -> {
            HypixelPlayer player = (HypixelPlayer) sender;
            String rawMode = context.get(modeArg).trim().toLowerCase(java.util.Locale.ROOT);
            AtlasManager.runAsync(player, () -> {
                if (rawMode.equals("stats")) {
                    AtlasManager.claimPendingRewards(player);
                    AtlasStats stats = AtlasManager.getStats(player.getUuid());
                    player.sendMessage(Text.of("<6><l>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬"));
                    player.sendMessage(Text.of("<e><l>YOUR ATLAS STATS"));
                    player.sendMessage(Text.of("<7>Total Verdicts: <e>" + stats.totalReviews()));
                    player.sendMessage(Text.of("<7>Accurate Verdicts: <a>" + stats.correctVerdicts()));
                    if (stats.totalReviews() >= 50) {
                        player.sendMessage(Text.of("<7>Accuracy: <e>" + String.format("%.1f%%", stats.accuracyPercent())));
                    } else {
                        player.sendMessage(Text.of("<7>Accuracy: <c>Requires 50 verdicts <8>(" + stats.totalReviews() + "/50)"));
                    }
                    player.sendMessage(Text.of("<6><l>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬"));
                    return;
                }

                if (rawMode.equals("list")) {
                    sendPendingList(player, null);
                    return;
                }

                String gameType = AtlasCase.normalizeGameType(rawMode);
                if (!AtlasManager.supportsGame(gameType)) {
                    player.sendMessage(Text.of("<c>Atlas replays are unavailable for this mode."));
                    return;
                }
                if (!AtlasManager.meetsModeRequirements(player, gameType)) {
                    player.sendMessage(Text.of("<c>You must be at least <6>Hypixel Level " + AtlasManager.MIN_HYPIXEL_LEVEL
                            + " <c>and have played <e>" + AtlasManager.MIN_GAMES_PLAYED + "+ <c>games in <e>"
                            + gameType + " <c>to review replays for this mode!"));
                    return;
                }
                AtlasCase next = AtlasManager.findNextCase(player.getUuid(), gameType);
                if (next == null) {
                    player.sendMessage(Text.of("<c>There are currently no pending Atlas cases for <e>" + gameType + "<c>!"));
                    return;
                }
                AtlasManager.sendToAtlasCase(player, next);
            });
        }, modeArg);

        var verdictArg = ArgumentType.String("verdict");
        command.addSyntax((sender, context) -> {
            HypixelPlayer player = (HypixelPlayer) sender;
            AtlasVerdict verdict = AtlasVerdict.fromInput(context.get(verdictArg));
            if (verdict == null) {
                player.sendMessage(Text.of("<c>Invalid verdict. Use: evident or insufficient."));
                return;
            }
            AtlasManager.submitViewedVerdict(player, verdict);
        }, ArgumentType.Literal("verdict"), verdictArg);

        var replayIdArg = ArgumentType.String("replayId");
        var suspectArg = ArgumentType.String("suspect");
        var gameTypeArg = ArgumentType.String("gameType");
        var reasonArg = ArgumentType.StringArray("reason");
        command.addSyntax((sender, context) -> {
            HypixelPlayer player = (HypixelPlayer) sender;
            if (!player.getRank().isStaff()) {
                player.sendMessage(Text.of("<c>Only staff can manually create Atlas cases."));
                return;
            }
            UUID replayId;
            try {
                replayId = UUID.fromString(context.get(replayIdArg));
            } catch (IllegalArgumentException e) {
                player.sendMessage(Text.of("<c>Invalid replay UUID."));
                return;
            }
            String suspectName = context.get(suspectArg);
            String gameType = AtlasCase.normalizeGameType(context.get(gameTypeArg));
            String reason = String.join(" ", context.get(reasonArg));
            AtlasManager.runAsync(player, () -> {
                UUID suspectUuid = AtlasManager.resolvePlayerUuid(suspectName);
                if (suspectUuid == null) {
                    player.sendMessage(Text.of("<c>Player not found."));
                    return;
                }
                if (!AtlasManager.supportsGame(gameType)) {
                    player.sendMessage(Text.of("<c>Atlas replays are unavailable for this mode."));
                    return;
                }

                AtlasCase created = AtlasManager.createCase(replayId, suspectUuid, suspectName, reason, gameType);
                player.sendMessage(Text.of("<a>Atlas case <e>{} <a>for <e>{} <a>({}).", created.caseId(), suspectName, created.formattedGameType()));
            });
        }, ArgumentType.Literal("create"), replayIdArg, suspectArg, gameTypeArg, reasonArg);

        var caseIdArg = ArgumentType.String("caseId");
        var resolveVerdictArg = ArgumentType.String("finalVerdict");
        var banReasonArg = ArgumentType.String("banReason").setSuggestionCallback((_, _, suggestion) -> {
            for (BanType type : BanType.values()) {
                suggest(suggestion, type.name(), "<c>{}", type.getReason() != null ? type.getReason() : type.name());
            }
        });

        command.addSyntax((sender, context) -> {
            HypixelPlayer player = (HypixelPlayer) sender;
            if (!player.getRank().isStaff()) {
                player.sendMessage(Text.of("<c>Only staff can review specific Atlas cases."));
                return;
            }
            UUID caseId;
            try {
                caseId = UUID.fromString(context.get(caseIdArg));
            } catch (IllegalArgumentException e) {
                player.sendMessage(Text.of("<c>Invalid case UUID."));
                return;
            }
            AtlasManager.runAsync(player, () -> {
                AtlasCase atlasCase = AtlasManager.getCase(caseId);
                if (atlasCase == null) {
                    player.sendMessage(Text.of("<c>Atlas case not found."));
                    return;
                }
                AtlasManager.sendToAtlasCase(player, atlasCase, true);
            });
        }, ArgumentType.Literal("review"), caseIdArg);

        command.addSyntax((sender, context) -> handleResolve((HypixelPlayer) sender,
                        context.get(caseIdArg),
                        AtlasVerdict.fromInput(context.get(resolveVerdictArg)),
                        null),
                ArgumentType.Literal("resolve"), caseIdArg, resolveVerdictArg);

        command.addSyntax((sender, context) -> handleResolve((HypixelPlayer) sender,
                        context.get(caseIdArg),
                        AtlasVerdict.fromInput(context.get(resolveVerdictArg)),
                        context.get(banReasonArg)),
                ArgumentType.Literal("resolve"), caseIdArg, resolveVerdictArg, banReasonArg);

        command.addSyntax((sender, context) -> handleResolve((HypixelPlayer) sender,
                        context.get(caseIdArg),
                        AtlasVerdict.EVIDENT_WITHOUT_DOUBT,
                        null),
                ArgumentType.Literal("accept"), caseIdArg);

        command.addSyntax((sender, context) -> handleResolve((HypixelPlayer) sender,
                        context.get(caseIdArg),
                        AtlasVerdict.EVIDENT_WITHOUT_DOUBT,
                        context.get(banReasonArg)),
                ArgumentType.Literal("accept"), caseIdArg, banReasonArg);

        command.addSyntax((sender, context) -> handleResolve((HypixelPlayer) sender,
                        context.get(caseIdArg),
                        AtlasVerdict.INSUFFICIENT_EVIDENCE,
                        null),
                ArgumentType.Literal("deny"), caseIdArg);

        var listModeArg = ArgumentType.String("listMode");
        command.addSyntax((sender, context) ->
                        AtlasManager.runAsync((HypixelPlayer) sender, () ->
                                sendPendingList((HypixelPlayer) sender, AtlasCase.normalizeGameType(context.get(listModeArg)))),
                ArgumentType.Literal("list"), listModeArg);

        var targetPlayerArg = ArgumentType.String("target");
        command.addSyntax((sender, context) -> {
            HypixelPlayer player = (HypixelPlayer) sender;
            if (!player.getRank().isStaff()) {
                player.sendMessage(Text.of("<c>Only staff can view Atlas punishment history."));
                return;
            }
            String targetName = context.get(targetPlayerArg);
            AtlasManager.runAsync(player, () -> {
                UUID targetUuid = AtlasManager.resolvePlayerUuid(targetName);
                if (targetUuid == null) {
                    player.sendMessage(Text.of("<c>Player not found."));
                    return;
                }
                int offenses = AtlasPunishmentHelper.getOffenseCount(targetUuid);
                String nextCheating = AtlasPunishmentHelper.formatDuration(
                        AtlasPunishmentHelper.durationMillisForOffense(BanType.BLACKLISTED_MODIFICATIONS, offenses + 1));
                String nextGameplay = AtlasPunishmentHelper.formatDuration(
                        AtlasPunishmentHelper.durationMillisForOffense(BanType.CROSS_TEAMING, offenses + 1));
                player.sendMessage(Text.of("<e>{} <7>Atlas Offenses: <c>{} <7>| Next Cheating/Boosting/Exploit: <c>{} <7>| Next Cross-Teaming: <e>{}",
                        targetName, offenses, nextCheating, nextGameplay));
            });
        }, ArgumentType.Literal("history"), targetPlayerArg);
    }

    private static void sendPendingList(HypixelPlayer player, String gameType) {
        if (!player.getRank().isStaff()) {
            player.sendMessage(Text.of("<c>Only staff can list pending Atlas cases."));
            return;
        }
        var pending = AtlasManager.getPendingCases(gameType);
        if (pending.isEmpty()) {
            player.sendMessage(Text.of("<7>There are no pending Atlas cases."));
            return;
        }
        player.sendMessage(Text.of("<e>Pending Atlas Cases (" + pending.size() + "):"));
        for (AtlasCase c : pending) {
            int evident = c.countVerdict(AtlasVerdict.EVIDENT_WITHOUT_DOUBT);
            int insufficient = c.countVerdict(AtlasVerdict.INSUFFICIENT_EVIDENCE);
            String suspectDisplay = c.suspectName() == null ? "Unknown" : c.suspectName();
            if (suspectDisplay.matches("Player\\d+") || suspectDisplay.equals("Suspect")) {
                try {
                    String resolved = HypixelPlayer.getRawName(c.suspectUuid());
                    if (resolved != null && !resolved.isEmpty() && !"null".equals(resolved)) {
                        suspectDisplay = resolved;
                    }
                } catch (Exception ignored) {
                }
            }
            player.sendMessage(Text.of("<7>- <e>" + c.caseId() + " <7>| " + c.formattedGameType()
                    + " | <c>{} <7>({}) | E:" + evident
                    + " (" + String.format("%.1f", c.weightedEvident()) + ") / I:" + insufficient
                    + " (" + String.format("%.1f", c.weightedInsufficient()) + ") "
                    + "<a><hover:'<e>Click to watch replay'><click:run:'/atlas review " + c.caseId() + "'>[Review]</click></hover> "
                    + "<b><hover:'<e>Click to resolve & ban'><click:suggest:'/atlas accept " + c.caseId() + "'>[Accept]</click></hover> "
                    + "<c><hover:'<e>Click to resolve as insufficient'><click:suggest:'/atlas deny " + c.caseId() + "'>[Deny]</click></hover>", suspectDisplay, c.reason()));
        }
    }

    private static void handleResolve(HypixelPlayer player,
                                      String rawCaseId,
                                      AtlasVerdict finalVerdict,
                                      String overrideBanType) {
        if (!player.getRank().isStaff()) {
            player.sendMessage(Text.of("<c>Only staff can manually resolve Atlas cases."));
            return;
        }
        UUID caseId;
        try {
            caseId = UUID.fromString(rawCaseId);
        } catch (IllegalArgumentException e) {
            player.sendMessage(Text.of("<c>Invalid case UUID."));
            return;
        }
        if (finalVerdict == null) {
            player.sendMessage(Text.of("<c>Invalid verdict. Use: evident or insufficient."));
            return;
        }
        if (overrideBanType != null && AtlasPunishmentHelper.parseBanType(overrideBanType) == null) {
            player.sendMessage(Text.of("<c>Unknown BanType: <e>{}", overrideBanType));
            return;
        }
        AtlasManager.runAsync(player, () -> {
            if (AtlasManager.resolveCaseAsStaff(player, caseId, finalVerdict, overrideBanType)) {
                player.sendMessage(Text.of("<a>Resolved Atlas case <e>" + caseId + " <a>as " + finalVerdict.coloredName() + "<a>."));
            } else {
                player.sendMessage(Text.of("<c>Atlas case was not found or was already resolved."));
            }
        });
    }
}
