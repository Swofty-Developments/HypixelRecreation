package net.swofty.commons.protocol.objects.replay;

import net.swofty.commons.protocol.JacksonSerializer;
import net.swofty.commons.protocol.RedisProtocol;
import net.swofty.commons.protocol.Serializer;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public class ChooseReplayProtocolObject extends RedisProtocol
        <ChooseReplayProtocolObject.ChooseReplayMessage,
            ChooseReplayProtocolObject.ChooseReplayResponse> {

    @Override
    public Serializer<ChooseReplayMessage> getSerializer() {
        return new JacksonSerializer<>(ChooseReplayMessage.class);
    }

    @Override
    public Serializer<ChooseReplayResponse> getReturnSerializer() {
        return new JacksonSerializer<>(ChooseReplayResponse.class);
    }

    public record ChooseReplayMessage(UUID player, String replayId, @Nullable String shareCode, @Nullable UUID atlasCaseId) {
        public ChooseReplayMessage(UUID player, String replayId, @Nullable String shareCode) {
            this(player, replayId, shareCode, null);
        }

        public ChooseReplayMessage(UUID player, String replayId) {
            this(player, replayId, null);
        }
    }

    public record ChooseReplayResponse(boolean error) {
    }
}
