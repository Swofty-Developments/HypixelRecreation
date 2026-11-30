package net.swofty.service.itemtracker;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import net.swofty.commons.TrackedItem;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.List;
import java.util.UUID;

public record TrackedItemsDatabase(UUID itemUUID) {
    public static MongoClient client;
    public static MongoDatabase database;
    public static MongoCollection<Document> collection;

    public static void connect(String connectionString) {
        ConnectionString cs = new ConnectionString(connectionString);
        MongoClientSettings settings = MongoClientSettings.builder().applyConnectionString(cs).build();
        client = MongoClients.create(settings);

        database = client.getDatabase("Minestom");
        collection = database.getCollection("tracked-items");
    }

    public static Integer getNumberMade(String itemType) {
        return (int) collection.countDocuments(Filters.eq("item-type", itemType));
    }

    public TrackedItem get() {
        TrackedItemSnapshot snapshot = getSnapshot();
        return snapshot == null ? null : snapshot.item();
    }

    public TrackedItemSnapshot getSnapshot() {
        Document document = collection.find(Filters.eq("_id", itemUUID.toString())).first();
        return document == null
                ? null
                : new TrackedItemSnapshot(
                        TrackedItem.fromDocument(document),
                        document.getList("attached-players", String.class)
                );
    }

    public boolean insertIfAbsent(TrackedItem trackedItem) {
        Document document = trackedItem.toDocument();
        var result = collection.updateOne(
                Filters.eq("_id", itemUUID.toString()),
                Updates.combine(
                        Updates.setOnInsert("created", document.getLong("created")),
                        Updates.setOnInsert("attached-players", document.get("attached-players")),
                        Updates.setOnInsert("item-type", document.getString("item-type")),
                        Updates.setOnInsert("number-made", document.getInteger("number-made"))
                ),
                new UpdateOptions().upsert(true)
        );
        return result.getUpsertedId() != null;
    }

    public record TrackedItemSnapshot(TrackedItem item, List<String> serializedOwnershipLogs) { }

    public boolean updateOwnershipLog(int index, int expectedSize, String expectedLog, String serializedLog) {
        return collection.updateOne(
                Filters.and(
                        Filters.eq("_id", itemUUID.toString()),
                        Filters.size("attached-players", expectedSize),
                        Filters.eq("attached-players." + index, expectedLog)
                ),
                Updates.set("attached-players." + index, serializedLog)
        ).getMatchedCount() > 0;
    }

    public boolean appendOwnershipLog(int expectedSize, String expectedLastLog, String serializedLog) {
        Bson expectedOwnership = expectedSize == 0
                ? Filters.size("attached-players", 0)
                : Filters.and(
                        Filters.size("attached-players", expectedSize),
                        Filters.eq("attached-players." + (expectedSize - 1), expectedLastLog)
                );
        return collection.updateOne(
                Filters.and(Filters.eq("_id", itemUUID.toString()), expectedOwnership),
                Updates.push("attached-players", serializedLog)
        ).getMatchedCount() > 0;
    }
}

