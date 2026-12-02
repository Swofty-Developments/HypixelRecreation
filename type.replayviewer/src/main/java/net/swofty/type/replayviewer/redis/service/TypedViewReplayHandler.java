package net.swofty.type.replayviewer.redis.service;

import net.minestom.server.timer.TaskSchedule;
import net.swofty.commons.protocol.RedisProtocol;
import net.swofty.commons.protocol.objects.game.ViewReplayPushProtocol;
import net.swofty.commons.redis.RedisMessageContext;
import net.swofty.commons.redis.RedisMessageHandler;
import net.swofty.type.generic.utility.ScheduleUtility;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class TypedViewReplayHandler implements RedisMessageHandler<ViewReplayPushProtocol.Request, ViewReplayPushProtocol.Response> {
    private static final Map<UUID, ViewReplayPushProtocol.Request> requests = new ConcurrentHashMap<>();

    private static final ViewReplayPushProtocol PROTOCOL = new ViewReplayPushProtocol();

    @Override
    public RedisProtocol<ViewReplayPushProtocol.Request, ViewReplayPushProtocol.Response> protocol() {
        return PROTOCOL;
    }

    @Override
    public ViewReplayPushProtocol.Response handle(ViewReplayPushProtocol.Request request, RedisMessageContext context) {
        requests.put(request.uuid(), request);
        ScheduleUtility.delay(
                () -> requests.remove(request.uuid(), request), TaskSchedule.seconds(60));
        return new ViewReplayPushProtocol.Response(true);
    }

    public static @Nullable ViewReplayPushProtocol.Request takeRequest(UUID playerId) {
        return requests.remove(playerId);
    }
}
