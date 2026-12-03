package net.swofty.commons.protocol.objects.game;

import net.swofty.commons.protocol.RedisProtocol;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public class ViewReplayPushProtocol
        extends RedisProtocol<ViewReplayPushProtocol.Request, ViewReplayPushProtocol.Response> {

    public ViewReplayPushProtocol() {
        super(Request.class, Response.class);
    }

    public record Request(UUID uuid, String replayId, @Nullable String shareCode, @Nullable UUID atlasCaseId) {
        public Request(UUID uuid, String replayId, @Nullable String shareCode) {
            this(uuid, replayId, shareCode, null);
        }
    }

    public record Response(boolean success) {}
}
