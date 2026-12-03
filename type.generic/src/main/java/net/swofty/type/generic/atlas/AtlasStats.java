package net.swofty.type.generic.atlas;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.bson.Document;

import java.util.HashSet;
import java.util.Set;

import java.util.UUID;

@Getter
@Accessors(fluent = true)
public final class AtlasStats {
    private final UUID playerUuid;
    private int totalReviews;
    private int correctVerdicts;
    private int currentStreak;
    private long atlasXp;
    private long pendingExperienceReward;
    @Getter(lombok.AccessLevel.NONE)
    private final Set<String> submittedCases = new HashSet<>();
    @Getter(lombok.AccessLevel.NONE)
    private final Set<String> resolvedCases = new HashSet<>();

    public AtlasStats(UUID playerUuid,
                      int totalReviews,
                      int correctVerdicts,
                      int currentStreak,
                      long atlasXp,
                      long pendingExperienceReward) {
        this.playerUuid = playerUuid;
        this.totalReviews = totalReviews;
        this.correctVerdicts = correctVerdicts;
        this.currentStreak = currentStreak;
        this.atlasXp = atlasXp;
        this.pendingExperienceReward = pendingExperienceReward;
    }

    public static AtlasStats empty(UUID playerUuid) {
        return new AtlasStats(playerUuid, 0, 0, 0, 0L, 0L);
    }

    void recordSubmittedReview(UUID caseId) {
        if (submittedCases.add(caseId.toString())) totalReviews++;
    }

    void recordConsensusOutcome(UUID caseId, boolean matched, long xpReward) {
        recordSubmittedReview(caseId);
        if (!resolvedCases.add(caseId.toString())) return;
        if (matched) {
            this.correctVerdicts++;
            this.currentStreak++;
            if (isRewardEligible()) {
                this.atlasXp += xpReward;
                this.pendingExperienceReward += xpReward;
            }
        } else {
            this.currentStreak = 0;
        }
    }

    public boolean isRewardEligible() {
        return totalReviews < 50 || accuracyPercent() >= 50.0;
    }

    public double voteWeight() {
        if (totalReviews < 50) {
            return 1.0;
        }
        double accuracy = accuracyPercent();
        if (accuracy < 30.0) {
            return 0.0;
        }
        if (accuracy < 50.0) {
            return 0.25;
        }
        return 0.5 + (accuracy / 100.0) * 0.5;
    }

    void restorePendingExperience(long amount) {
        pendingExperienceReward += amount;
    }

    public long claimPendingExperience() {
        long claimed = this.pendingExperienceReward;
        this.pendingExperienceReward = 0L;
        return claimed;
    }

    public double accuracyPercent() {
        return totalReviews == 0 ? 0.0 : (correctVerdicts * 100.0) / totalReviews;
    }

    public Document toDocument() {
        return new Document("_id", playerUuid.toString())
                .append("totalReviews", totalReviews)
                .append("correctVerdicts", correctVerdicts)
                .append("currentStreak", currentStreak)
                .append("atlasXp", atlasXp)
                .append("pendingExperienceReward", pendingExperienceReward)
                .append("submittedCases", submittedCases.stream().toList())
                .append("resolvedCases", resolvedCases.stream().toList());
    }

    public static AtlasStats fromDocument(Document doc) {
        UUID playerUuid = UUID.fromString(doc.getString("_id"));
        int totalReviews = doc.getInteger("totalReviews", 0);
        int correctVerdicts = doc.getInteger("correctVerdicts", 0);
        int currentStreak = doc.getInteger("currentStreak", 0);
        long atlasXp = doc.getLong("atlasXp") != null ? doc.getLong("atlasXp") : 0L;
        long pending = doc.getLong("pendingExperienceReward") != null ? doc.getLong("pendingExperienceReward") : 0L;
        AtlasStats stats = new AtlasStats(playerUuid, totalReviews, correctVerdicts, currentStreak, atlasXp, pending);
        if (doc.containsKey("submittedCases")) stats.submittedCases.addAll(doc.getList("submittedCases", String.class));
        if (doc.containsKey("resolvedCases")) stats.resolvedCases.addAll(doc.getList("resolvedCases", String.class));
        return stats;
    }
}
