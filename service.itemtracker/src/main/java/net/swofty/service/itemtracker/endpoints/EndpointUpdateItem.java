package net.swofty.service.itemtracker.endpoints;

import com.mongodb.MongoWriteException;
import net.swofty.commons.TrackedItem;
import net.swofty.commons.protocol.objects.itemtracker.TrackedItemUpdateProtocol;
import net.swofty.commons.redis.RedisMessageContext;
import net.swofty.commons.redis.RedisMessageHandler;
import net.swofty.service.itemtracker.TrackedItemsDatabase;
import net.swofty.service.itemtracker.TrackedItemsDatabase.TrackedItemSnapshot;

import java.util.UUID;

public class EndpointUpdateItem implements RedisMessageHandler<
        TrackedItemUpdateProtocol.TrackedItemUpdateMessage,
        TrackedItemUpdateProtocol.TrackedItemUpdateResponse> {

    @Override
    public TrackedItemUpdateProtocol protocol() {
        return new TrackedItemUpdateProtocol();
    }

    @Override
    public TrackedItemUpdateProtocol.TrackedItemUpdateResponse handle(TrackedItemUpdateProtocol.TrackedItemUpdateMessage messageObject, RedisMessageContext context) {
        UUID itemUUID = messageObject.itemUUID();
        UUID attachedPlayerUUID = messageObject.attachedPlayerUUID();
        UUID attachedPlayerProfile = messageObject.attachedPlayerProfile();
        String itemType = messageObject.itemType();

        Thread.startVirtualThread(() -> {
            TrackedItemsDatabase database = new TrackedItemsDatabase(itemUUID);
            TrackedItemSnapshot snapshot = database.getSnapshot();
            if (snapshot == null) {
                TrackedItem newItem = TrackedItem.newTrackedItem(
                        itemUUID,
                        attachedPlayerUUID,
                        attachedPlayerProfile,
                        itemType,
                        TrackedItemsDatabase.getNumberMade(itemType)
                );
                try {
                    if (database.insertIfAbsent(newItem)) return;
                } catch (MongoWriteException exception) {
                    if (exception.getCode() != 11000) throw exception;
                }
                snapshot = database.getSnapshot();
            }

            while (snapshot != null) {
                TrackedItem item = snapshot.item();
                int previousLogCount = item.getAttachedPlayers().size();
                String previousLastLog = previousLogCount == 0 ? null
                        : snapshot.serializedOwnershipLogs().getLast();
                item.addOrUpdateAttachedPlayer(attachedPlayerUUID, attachedPlayerProfile);
                TrackedItem.PlayerOwnershipLog lastLog = item.getAttachedPlayers().getLast();
                boolean updated = item.getAttachedPlayers().size() == previousLogCount
                        ? database.updateOwnershipLog(previousLogCount - 1, previousLogCount,
                                previousLastLog, lastLog.toJson())
                        : database.appendOwnershipLog(previousLogCount, previousLastLog, lastLog.toJson());
                if (updated) return;
                snapshot = database.getSnapshot();
            }
        });

        return new TrackedItemUpdateProtocol.TrackedItemUpdateResponse();
    }
}
