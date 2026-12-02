package net.swofty.type.generic.command.commands.atlas;

import net.minestom.server.command.builder.arguments.ArgumentType;
import net.swofty.commons.ServiceType;
import net.swofty.commons.protocol.objects.replay.ReplayListProtocolObject;
import net.swofty.commons.text.Text;
import net.swofty.proxyapi.ProxyService;
import net.swofty.type.generic.atlas.AtlasManager;
import net.swofty.type.generic.command.CommandParameters;
import net.swofty.type.generic.command.HypixelCommand;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.generic.user.categories.Rank;

import java.util.UUID;

@CommandParameters(
        description = "Report a player to Watchdog and queue their latest replay for Atlas",
        usage = "/wdr <player> [cheat...]",
        permission = Rank.DEFAULT,
        allowsConsole = false,
        labels = "wdr watchdogreport"
)
public class WdrCommand extends HypixelCommand {

    @Override
    public void registerUsage(MinestomCommand command) {
        var targetArg = ArgumentType.String("player");
        var reasonArg = ArgumentType.StringArray("reason");

        command.setDefaultExecutor((sender, _) ->
                sender.sendMessage(Text.of("<c>Usage: /wdr <player> [reason]")));

        command.addSyntax((sender, context) -> {
            submitReport((HypixelPlayer) sender, context.get(targetArg), "Hacking");
        }, targetArg);

        command.addSyntax((sender, context) -> {
            String reason = String.join(" ", context.get(reasonArg));
            submitReport((HypixelPlayer) sender, context.get(targetArg), reason);
        }, targetArg, reasonArg);
    }

    private static void submitReport(HypixelPlayer reporter, String suspectName, String reason) {
        AtlasManager.runAsync(reporter, () -> {
            UUID suspectUuid = AtlasManager.resolvePlayerUuid(suspectName);
            if (suspectUuid == null) {
                reporter.sendMessage(Text.of("<c>Player not found."));
                return;
            }
            if (suspectUuid.equals(reporter.getUuid())) {
                reporter.sendMessage(Text.of("<c>You cannot report yourself."));
                return;
            }
            ProxyService replayService = new ProxyService(ServiceType.REPLAY);
            var request = new ReplayListProtocolObject.ListRequest(suspectUuid, 1, null);
            var response = replayService.<ReplayListProtocolObject.ListRequest, ReplayListProtocolObject.ListResponse>handleRequest(request)
                    .orTimeout(10, java.util.concurrent.TimeUnit.SECONDS).join();
            if (response.success() && response.replays() != null && !response.replays().isEmpty()) {
                var latest = response.replays().getFirst();
                if (AtlasManager.supportsGame(latest.gameTypeName())) {
                    AtlasManager.createCase(latest.replayId(), suspectUuid, suspectName, reason, latest.gameTypeName());
                    reporter.sendMessage(Text.of("<a>[WATCHDOG] Thank you for your report against <e>{} <a>({})!", suspectName, reason));
                    return;
                }
            }
            reporter.sendMessage(Text.of("<c>No reviewable replay was found for {}.", suspectName));
        });
    }
}
