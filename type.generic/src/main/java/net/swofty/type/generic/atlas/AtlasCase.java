package net.swofty.type.generic.atlas;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.bson.Document;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Getter
@Accessors(fluent = true)
public final class AtlasCase {
    private final UUID caseId;
    private final UUID replayId;
    private final UUID suspectUuid;
    private final String suspectName;
    private final String reason;
    private final String gameType;
    private final long createdAt;
    private final Map<UUID, AtlasVerdict> verdicts;
    private final Set<UUID> rewardedReviewers;
    private volatile boolean resolved;
    @Nullable
    private volatile AtlasVerdict finalVerdict;
    private double weightedEvident;
    private double weightedInsufficient;

    private AtlasCase(UUID caseId,
                     UUID replayId,
                     UUID suspectUuid,
                     String suspectName,
                     String reason,
                     String gameType,
                     long createdAt,
                     Map<UUID, AtlasVerdict> verdicts,
                     Set<UUID> rewardedReviewers,
                     boolean resolved,
                     @Nullable AtlasVerdict finalVerdict,
                     double weightedEvident,
                     double weightedInsufficient) {
        this.caseId = caseId;
        this.replayId = replayId;
        this.suspectUuid = suspectUuid;
        this.suspectName = suspectName;
        this.reason = reason;
        this.gameType = normalizeGameType(gameType);
        this.createdAt = createdAt;
        this.verdicts = new ConcurrentHashMap<>(verdicts);
        this.rewardedReviewers = ConcurrentHashMap.newKeySet();
        this.rewardedReviewers.addAll(rewardedReviewers);
        this.resolved = resolved;
        this.finalVerdict = finalVerdict;
        this.weightedEvident = weightedEvident;
        this.weightedInsufficient = weightedInsufficient;
    }

    public static AtlasCase createNew(UUID replayId, UUID suspectUuid, String suspectName, String reason, String gameType) {
        return new AtlasCase(
                UUID.nameUUIDFromBytes((replayId + ":" + suspectUuid).getBytes(StandardCharsets.UTF_8)),
                replayId,
                suspectUuid,
                suspectName,
                reason,
                gameType,
                System.currentTimeMillis(),
                Map.of(),
                Set.of(),
                false,
                null,
                0.0,
                0.0
        );
    }

    public static String normalizeGameType(String gameType) {
        if (gameType == null) return "BEDWARS";
        String upper = gameType.trim().toUpperCase(Locale.ROOT).replace(" ", "_");
        return switch (upper) {
            case "BW", "BEDWARS", "BED_WARS" -> "BEDWARS";
            case "SW", "SKYWARS", "SKY_WARS" -> "SKYWARS";
            case "MM", "MURDER", "MURDERMYSTERY", "MURDER_MYSTERY" -> "MURDER_MYSTERY";
            default -> upper;
        };
    }

    public String formattedGameType() {
        return switch (gameType) {
            case "BEDWARS" -> "BedWars";
            case "SKYWARS" -> "SkyWars";
            case "MURDER_MYSTERY" -> "Murder Mystery";
            default -> gameType;
        };
    }

    public boolean hasReviewed(UUID reviewerUuid) {
        return verdicts.containsKey(reviewerUuid);
    }

    void submitVerdict(UUID reviewerUuid, AtlasVerdict verdict, double voteWeight) {
        if (verdicts.putIfAbsent(reviewerUuid, verdict) == null && voteWeight > 0.0) {
            if (verdict == AtlasVerdict.EVIDENT_WITHOUT_DOUBT) {
                weightedEvident += voteWeight;
            } else {
                weightedInsufficient += voteWeight;
            }
        }
    }

    public int countVerdict(AtlasVerdict verdict) {
        int count = 0;
        for (AtlasVerdict value : verdicts.values()) {
            if (value == verdict) count++;
        }
        return count;
    }

    void resolve(AtlasVerdict verdict) {
        this.finalVerdict = verdict;
        this.resolved = true;
    }

    public Document toDocument() {
        Document verdictDoc = new Document();
        for (var entry : verdicts.entrySet()) {
            verdictDoc.append(entry.getKey().toString(), entry.getValue().name());
        }
        return new Document("_id", caseId.toString())
                .append("replayId", replayId.toString())
                .append("suspectUuid", suspectUuid.toString())
                .append("suspectName", suspectName)
                .append("reason", reason)
                .append("gameType", gameType)
                .append("createdAt", createdAt)
                .append("verdicts", verdictDoc)
                .append("rewardedReviewers", rewardedReviewers.stream().map(UUID::toString).toList())
                .append("resolved", resolved)
                .append("finalVerdict", finalVerdict != null ? finalVerdict.name() : null)
                .append("weightedEvident", weightedEvident)
                .append("weightedInsufficient", weightedInsufficient);
    }

    public static AtlasCase fromDocument(Document doc) {
        UUID caseId = UUID.fromString(doc.getString("_id"));
        UUID replayId = UUID.fromString(doc.getString("replayId"));
        UUID suspectUuid = UUID.fromString(doc.getString("suspectUuid"));
        String suspectName = doc.getString("suspectName");
        String reason = doc.getString("reason");
        String gameType = doc.getString("gameType");
        long createdAt = doc.getLong("createdAt") != null ? doc.getLong("createdAt") : System.currentTimeMillis();

        Map<UUID, AtlasVerdict> verdicts = new HashMap<>();
        Document verdictDoc = doc.get("verdicts", Document.class);
        if (verdictDoc != null) {
            for (String key : verdictDoc.keySet()) {
                AtlasVerdict verdict = AtlasVerdict.fromInput(verdictDoc.getString(key));
                if (verdict != null) {
                    verdicts.put(UUID.fromString(key), verdict);
                }
            }
        }

        Set<UUID> rewarded = new HashSet<>();
        List<String> rewardedList = doc.getList("rewardedReviewers", String.class);
        if (rewardedList != null) {
            for (String s : rewardedList) {
                rewarded.add(UUID.fromString(s));
            }
        }

        boolean resolved = Boolean.TRUE.equals(doc.getBoolean("resolved"));
        String finalStr = doc.getString("finalVerdict");
        AtlasVerdict finalVerdict = finalStr != null ? AtlasVerdict.fromInput(finalStr) : null;
        double weightedEvident = doc.getDouble("weightedEvident") != null ? doc.getDouble("weightedEvident") : 0.0;
        double weightedInsufficient = doc.getDouble("weightedInsufficient") != null ? doc.getDouble("weightedInsufficient") : 0.0;

        return new AtlasCase(caseId, replayId, suspectUuid, suspectName, reason, gameType,
                createdAt, verdicts, rewarded, resolved, finalVerdict, weightedEvident, weightedInsufficient);
    }
}
