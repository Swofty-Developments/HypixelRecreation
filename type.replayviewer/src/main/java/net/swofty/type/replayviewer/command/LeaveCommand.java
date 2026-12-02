package net.swofty.type.replayviewer.command;

import net.swofty.commons.text.Text;
import net.swofty.type.generic.command.CommandParameters;
import net.swofty.type.generic.command.HypixelCommand;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.generic.user.categories.Rank;
import net.swofty.type.replayviewer.TypeReplayViewerLoader;

@CommandParameters(
        description = "Return to your previous lobby",
        usage = "/l",
        permission = Rank.DEFAULT,
        allowsConsole = false,
        labels = "l"
)
public class LeaveCommand extends HypixelCommand {
    @Override
    public void registerUsage(MinestomCommand command) {
        command.setDefaultExecutor((sender, _) -> {
            HypixelPlayer player = (HypixelPlayer) sender;
            player.sendMessage(Text.key("replays.leaving_replay"));
            TypeReplayViewerLoader.leaveReplay(player);
        });
    }
}
