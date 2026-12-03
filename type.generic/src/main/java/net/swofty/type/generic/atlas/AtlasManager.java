package net.swofty.type.generic.atlas;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import net.minestom.server.utils.mojang.MojangUtils;
import net.swofty.commons.ServerType;
import net.swofty.commons.ServiceType;
import net.swofty.commons.bedwars.BedWarsModeStats;
import net.swofty.commons.bedwars.BedwarsLeaderboardMode;
import net.swofty.commons.bedwars.BedwarsLeaderboardPeriod;
import net.swofty.commons.protocol.objects.replay.ChooseReplayProtocolObject;
import net.swofty.commons.punishment.template.BanType;
import net.swofty.commons.skywars.SkywarsLeaderboardMode;
import net.swofty.commons.skywars.SkywarsLeaderboardPeriod;
import net.swofty.commons.skywars.SkywarsModeStats;
import net.swofty.commons.text.Text;
import net.swofty.proxyapi.ProxyService;
import net.swofty.type.generic.HypixelGenericLoader;
import net.swofty.type.generic.data.HypixelDataHandler;
import net.swofty.type.generic.data.datapoints.DatapointBedWarsModeStats;
import net.swofty.type.generic.data.datapoints.DatapointLong;
import net.swofty.type.generic.data.datapoints.DatapointSkywarsModeStats;
import net.swofty.type.generic.data.handlers.BedWarsDataHandler;
import net.swofty.type.generic.data.handlers.MurderMysteryDataHandler;
import net.swofty.type.generic.data.handlers.SkywarsDataHandler;
import net.swofty.type.generic.data.mongodb.MongoConnection;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.generic.utility.ScheduleUtility;
import org.bson.Document;
import org.jetbrains.annotations.Nullable;
import org.tinylog.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

public final class AtlasManager {
    public static final int MIN_HYPIXEL_LEVEL = 50;
    public static final int MIN_GAMES_PLAYED = 500;
    public static final long VERDICT_HYPIXEL_XP_REWARD = 2000L;

    private static final String CASES_COLLECTION = "atlas_cases";
    private static final String ACTIVE_COLLECTION = "atlas_active_reviews";
    private static final String STATS_COLLECTION = "atlas_stats";

    private static final Map<UUID, AtlasCase> FALLBACK_CASES = new ConcurrentHashMap<>();
    private static final Map<UUID, Review> FALLBACK_ACTIVE = new ConcurrentHashMap<>();
    private static final Map<UUID, AtlasStats> FALLBACK_STATS = new ConcurrentHashMap<>();

    private record Review(UUID caseId, UUID replayId, boolean staff) {}

    private AtlasManager() {
    }

    private static volatile BiConsumer<HypixelPlayer, AtlasCase> replayServerLauncher;
    private static volatile Consumer<HypixelPlayer> postVerdictHandler;
    private static volatile Function<HypixelPlayer, AtlasCase> viewedCase = _ -> null;
    private static volatile Consumer<HypixelPlayer> verdictMenu = _ -> {};

    public static void registerVerdictControls(Function<HypixelPlayer, AtlasCase> caseLookup, Consumer<HypixelPlayer> menu) {
        viewedCase = caseLookup;
        verdictMenu = menu;
    }

    public static boolean openVerdictMenu(HypixelPlayer player) {
        if (viewedCase.apply(player) == null) return false;
        verdictMenu.accept(player);
        return true;
    }

    public static void runAsync(HypixelPlayer player, Runnable action) {
        Thread.startVirtualThread(() -> {
            try {
                action.run();
            } catch (Exception exception) {
                Logger.error(exception, "Atlas operation failed for {}", player.getUuid());
                ScheduleUtility.nextTick(() -> {
                    if (player.isOnline()) player.sendMessage(Text.of("<c>Atlas is temporarily unavailable."));
                });
            }
        });
    }

    public static boolean supportsGame(String gameType) {
        return switch (AtlasCase.normalizeGameType(gameType)) {
            case "BEDWARS", "MURDER_MYSTERY" -> true;
            default -> false;
        };
    }

    public static boolean meetsRequirements(HypixelPlayer player) {
        return player.getRank().isStaff() || player.getExperienceHandler().getLevel() >= MIN_HYPIXEL_LEVEL;
    }

    public static boolean meetsGamesRequirement(HypixelPlayer player, String gameType) {
        return player.getRank().isStaff() || getGamesPlayed(player.getUuid(), gameType) >= MIN_GAMES_PLAYED;
    }

    public static boolean meetsModeRequirements(HypixelPlayer player, String gameType) {
        return meetsRequirements(player) && meetsGamesRequirement(player, gameType);
    }

    public static long getGamesPlayed(UUID playerUuid, String gameType) {
        String normalized = AtlasCase.normalizeGameType(gameType);
        try {
            return switch (normalized) {
                case "BEDWARS" -> {
                    BedWarsDataHandler handler = BedWarsDataHandler.bedwarsCache.get(playerUuid);
                    if (handler == null) {
                        handler = (BedWarsDataHandler) new BedWarsDataHandler().initWithDefaults(playerUuid);
                        handler.loadBackedData();
                    }
                    BedWarsModeStats stats = handler.get(BedWarsDataHandler.Data.MODE_STATS, DatapointBedWarsModeStats.class).getValue();
                    yield stats.getWins(BedwarsLeaderboardMode.ALL, BedwarsLeaderboardPeriod.LIFETIME)
                            + stats.getLosses(BedwarsLeaderboardMode.ALL, BedwarsLeaderboardPeriod.LIFETIME);
                }
                case "SKYWARS" -> {
                    SkywarsDataHandler handler = SkywarsDataHandler.skywarsCache.get(playerUuid);
                    if (handler == null) {
                        handler = (SkywarsDataHandler) new SkywarsDataHandler().initWithDefaults(playerUuid);
                        handler.loadBackedData();
                    }
                    SkywarsModeStats stats = handler.get(SkywarsDataHandler.Data.MODE_STATS, DatapointSkywarsModeStats.class).getValue();
                    yield stats.getWins(SkywarsLeaderboardMode.ALL, SkywarsLeaderboardPeriod.LIFETIME)
                            + stats.getLosses(SkywarsLeaderboardMode.ALL, SkywarsLeaderboardPeriod.LIFETIME);
                }
                case "MURDER_MYSTERY" -> {
                    MurderMysteryDataHandler handler = MurderMysteryDataHandler.murderMysteryCache.get(playerUuid);
                    if (handler == null) {
                        handler = (MurderMysteryDataHandler) new MurderMysteryDataHandler().initWithDefaults(playerUuid);
                        handler.loadBackedData();
                    }
                    yield handler.get(MurderMysteryDataHandler.Data.TOTAL_GAMES, DatapointLong.class).getValue();
                }
                default -> 0L;
            };
        } catch (Exception exception) {
            Logger.warn(exception, "Could not load {} games played for {}", normalized, playerUuid);
            return 0L;
        }
    }

    public static AtlasCase createCase(UUID replayId, UUID suspectUuid, String suspectName, String reason, String gameType) {
        AtlasCase atlasCase = AtlasCase.createNew(replayId, suspectUuid, suspectName, reason, gameType);
        MongoCollection<Document> collection = MongoConnection.collection(CASES_COLLECTION);
        if (collection == null) return FALLBACK_CASES.computeIfAbsent(atlasCase.caseId(), _ -> atlasCase);
        var existing = collection.findOneAndUpdate(Filters.eq("_id", atlasCase.caseId().toString()),
                new Document("$setOnInsert", atlasCase.toDocument()),
                new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
        return AtlasCase.fromDocument(existing);
    }

    public static List<AtlasCase> getPendingCases(@Nullable String gameType) {
        String normalized = gameType == null ? null : AtlasCase.normalizeGameType(gameType);
        List<AtlasCase> result = new ArrayList<>();
        MongoCollection<Document> col = MongoConnection.collection(CASES_COLLECTION);
        if (col != null) {
            var pending = Filters.eq("resolved", false);
            var filter = normalized == null ? pending : Filters.and(pending, Filters.eq("gameType", normalized));
            for (Document doc : col.find(filter).sort(Sorts.ascending("createdAt", "_id"))) {
                result.add(AtlasCase.fromDocument(doc));
            }
            return result;
        }
        for (AtlasCase c : FALLBACK_CASES.values()) {
            if (!c.resolved() && (normalized == null || c.gameType().equals(normalized))) {
                result.add(c);
            }
        }
        return result;
    }

    @Nullable
    public static AtlasCase findNextCase(UUID reviewerUuid, String gameType) {
        MongoCollection<Document> collection = MongoConnection.collection(CASES_COLLECTION);
        if (collection != null) {
            Document next = collection.find(Filters.and(
                    Filters.eq("resolved", false), Filters.eq("gameType", AtlasCase.normalizeGameType(gameType)),
                    Filters.ne("suspectUuid", reviewerUuid.toString()), Filters.exists("verdicts." + reviewerUuid, false)))
                    .sort(Sorts.ascending("createdAt", "_id")).first();
            return next == null ? null : AtlasCase.fromDocument(next);
        }
        for (AtlasCase c : getPendingCases(gameType)) {
            if (!c.hasReviewed(reviewerUuid) && !c.suspectUuid().equals(reviewerUuid)) {
                return c;
            }
        }
        return null;
    }

    @Nullable
    public static AtlasCase getCase(UUID caseId) {
        MongoCollection<Document> col = MongoConnection.collection(CASES_COLLECTION);
        if (col != null) {
            Document doc = col.find(Filters.eq("_id", caseId.toString())).first();
            return doc != null ? AtlasCase.fromDocument(doc) : null;
        }
        return FALLBACK_CASES.get(caseId);
    }

    private static void startReview(UUID reviewerUuid, AtlasCase atlasCase, boolean staffReview) {
        MongoCollection<Document> collection = MongoConnection.collection(ACTIVE_COLLECTION);
        if (collection == null) {
            FALLBACK_ACTIVE.put(reviewerUuid, new Review(atlasCase.caseId(), atlasCase.replayId(), staffReview));
            return;
        }
        Document review = new Document("_id", reviewerUuid.toString())
                .append("caseId", atlasCase.caseId().toString())
                .append("replayId", atlasCase.replayId().toString())
                .append("staffReview", staffReview);
        collection.replaceOne(Filters.eq("_id", reviewerUuid.toString()), review, new ReplaceOptions().upsert(true));
    }

    private static @Nullable Review getReview(UUID reviewerUuid) {
        MongoCollection<Document> collection = MongoConnection.collection(ACTIVE_COLLECTION);
        if (collection == null) return FALLBACK_ACTIVE.get(reviewerUuid);
        Document review = collection.find(Filters.eq("_id", reviewerUuid.toString())).first();
        return review == null ? null : new Review(UUID.fromString(review.getString("caseId")),
                UUID.fromString(review.getString("replayId")), Boolean.TRUE.equals(review.getBoolean("staffReview")));
    }

    public static @Nullable AtlasCase getActiveReview(UUID reviewerUuid, UUID replayId, UUID caseId) {
        Review review = getReview(reviewerUuid);
        return review != null && review.replayId().equals(replayId) && review.caseId().equals(caseId) ? getCase(review.caseId()) : null;
    }

    public static void clearActiveReview(UUID reviewerUuid, UUID caseId) {
        MongoCollection<Document> collection = MongoConnection.collection(ACTIVE_COLLECTION);
        if (collection == null) {
            FALLBACK_ACTIVE.computeIfPresent(reviewerUuid, (_, review) -> review.caseId().equals(caseId) ? null : review);
        } else {
            collection.deleteOne(Filters.and(Filters.eq("_id", reviewerUuid.toString()), Filters.eq("caseId", caseId.toString())));
        }
    }

    public static void submitViewedVerdict(HypixelPlayer reviewer, AtlasVerdict verdict) {
        submitViewedVerdict(reviewer, viewedCase.apply(reviewer), verdict);
    }

    public static void submitViewedVerdict(HypixelPlayer reviewer, @Nullable AtlasCase viewed, AtlasVerdict verdict) {
        if (viewed == null || viewedCase.apply(reviewer) != viewed) {
            reviewer.sendMessage(Text.of("<c>You are not currently reviewing an Atlas case."));
            return;
        }
        runAsync(reviewer, () -> {
            boolean submitted = submitVerdict(reviewer, viewed.caseId(), verdict);
            ScheduleUtility.nextTick(() -> {
                if (!reviewer.isOnline() || viewedCase.apply(reviewer) != viewed) return;
                if (submitted) {
                    reviewer.sendMessage(Text.of("<a>Atlas verdict submitted! Thank you :)"));
                    handlePostVerdict(reviewer);
                } else {
                    reviewer.sendMessage(Text.of("<c>This Atlas case is no longer available for review."));
                    reviewer.closeInventory();
                }
            });
        });
    }

    private static boolean submitVerdict(HypixelPlayer reviewer, UUID caseId, AtlasVerdict verdict) {
        UUID reviewerId = reviewer.getUuid();
        Review review = getReview(reviewerId);
        if (review == null || !review.caseId().equals(caseId)) return false;
        boolean staff = review.staff() && reviewer.getRank().isStaff();
        double weight = getStats(reviewerId).voteWeight();
        boolean voted = recordVote(caseId, reviewerId, verdict, weight);
        if (!voted && !staff) {
            AtlasCase atlasCase = getCase(caseId);
            if (atlasCase == null || atlasCase.resolved() || atlasCase.verdicts().get(reviewerId) != verdict) return false;
        }
        if (voted || !staff) {
            updateStats(reviewerId, stats -> {
                stats.recordSubmittedReview(caseId);
                return null;
            });
        }
        if (staff && !resolveCaseAsStaff(reviewer, caseId, verdict, null)) return false;
        clearActiveReview(reviewerId, caseId);
        claimPendingRewards(reviewer);
        return true;
    }

    private static boolean recordVote(UUID caseId, UUID reviewerId, AtlasVerdict verdict, double weight) {
        MongoCollection<Document> collection = MongoConnection.collection(CASES_COLLECTION);
        if (collection == null) {
            AtlasCase atlasCase = FALLBACK_CASES.get(caseId);
            if (atlasCase == null) return false;
            synchronized (atlasCase) {
                if (atlasCase.resolved() || atlasCase.suspectUuid().equals(reviewerId) || atlasCase.hasReviewed(reviewerId)) return false;
                atlasCase.submitVerdict(reviewerId, verdict, weight);
                return true;
            }
        }
        String vote = "verdicts." + reviewerId;
        String tally = verdict == AtlasVerdict.EVIDENT_WITHOUT_DOUBT ? "weightedEvident" : "weightedInsufficient";
        return collection.updateOne(Filters.and(Filters.eq("_id", caseId.toString()), Filters.eq("resolved", false),
                        Filters.ne("suspectUuid", reviewerId.toString()), Filters.exists(vote, false)),
                Updates.combine(Updates.set(vote, verdict.name()), Updates.inc(tally, weight))).getModifiedCount() == 1;
    }

    public static void registerReplayLauncher(BiConsumer<HypixelPlayer, AtlasCase> launcher) {
        replayServerLauncher = launcher;
    }

    public static void registerPostVerdictHandler(Consumer<HypixelPlayer> handler) {
        postVerdictHandler = handler;
    }

    private static void handlePostVerdict(HypixelPlayer player) {
        Consumer<HypixelPlayer> handler = postVerdictHandler;
        if (handler != null) handler.accept(player);
    }

    public static @Nullable UUID resolvePlayerUuid(String username) {
        if (!username.matches("[a-zA-Z0-9_]{1,16}")) return null;
        for (HypixelPlayer player : HypixelGenericLoader.getLoadedPlayers()) {
            if (player.getUsername().equalsIgnoreCase(username)) return player.getUuid();
        }
        UUID cached = HypixelDataHandler.getPotentialUUIDFromName(username);
        if (cached != null) return cached;
        try {
            return MojangUtils.getUUID(username);
        } catch (Exception exception) {
            Logger.debug(exception, "Could not resolve Atlas player {}", username);
            return null;
        }
    }

    public static boolean resolveCaseAsStaff(HypixelPlayer staff, UUID caseId, AtlasVerdict verdict, @Nullable String overrideBanType) {
        if (!staff.getRank().isStaff()) return false;
        AtlasCase atlasCase;
        MongoCollection<Document> collection = MongoConnection.collection(CASES_COLLECTION);
        if (collection == null) {
            atlasCase = FALLBACK_CASES.get(caseId);
            if (atlasCase == null) return false;
            synchronized (atlasCase) {
                if (atlasCase.resolved()) return false;
                atlasCase.resolve(verdict);
                if (verdict == AtlasVerdict.EVIDENT_WITHOUT_DOUBT) {
                    AtlasPunishmentHelper.punishForResolvedCase(staff, atlasCase,
                            AtlasPunishmentHelper.resolveBanType(atlasCase, overrideBanType));
                }
            }
        } else {
            var id = Filters.eq("_id", caseId.toString());
            Document resolved = collection.findOneAndUpdate(
                    Filters.and(id, Filters.eq("resolved", false)),
                    Updates.combine(Updates.set("resolved", true), Updates.set("finalVerdict", verdict.name())),
                    new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
            if (resolved == null) resolved = collection.find(id).first();
            if (resolved == null) return false;
            atlasCase = AtlasCase.fromDocument(resolved);
            if (atlasCase.finalVerdict() != verdict) return false;
            if (verdict == AtlasVerdict.EVIDENT_WITHOUT_DOUBT) {
                applyPunishment(staff, atlasCase, overrideBanType, collection);
            }
        }
        reconcileVerdicts(atlasCase, verdict);
        return true;
    }

    private static void applyPunishment(HypixelPlayer staff, AtlasCase atlasCase, String override,
                                        MongoCollection<Document> collection) {
        var id = Filters.eq("_id", atlasCase.caseId().toString());
        long now = System.currentTimeMillis();
        long leaseEnd = now + TimeUnit.MINUTES.toMillis(1);
        // Keep a retryable lease while the punishment service and the case database are updated.
        var claimed = collection.updateOne(Filters.and(id, Filters.ne("punishmentApplied", true),
                        Filters.or(Filters.exists("punishmentLease", false), Filters.lt("punishmentLease", now))),
                Updates.set("punishmentLease", leaseEnd));
        if (claimed.getModifiedCount() == 0) return;

        boolean applied = false;
        try {
            BanType banType = AtlasPunishmentHelper.resolveBanType(atlasCase, override);
            applied = AtlasPunishmentHelper.punishForResolvedCase(staff, atlasCase, banType);
        } finally {
            collection.updateOne(Filters.and(id, Filters.eq("punishmentLease", leaseEnd)),
                    Updates.combine(Updates.set("punishmentApplied", applied), Updates.unset("punishmentLease")));
        }
    }

    private static void reconcileVerdicts(AtlasCase atlasCase, AtlasVerdict verdict) {
        for (var entry : atlasCase.verdicts().entrySet()) {
            if (atlasCase.rewardedReviewers().contains(entry.getKey())) continue;
            updateStats(entry.getKey(), stats -> {
                stats.recordConsensusOutcome(atlasCase.caseId(), entry.getValue() == verdict, VERDICT_HYPIXEL_XP_REWARD);
                return null;
            });
        }
    }

    public static void claimPendingRewards(HypixelPlayer player) {
        if (getStats(player.getUuid()).pendingExperienceReward() == 0) return;
        long pending = updateStats(player.getUuid(), AtlasStats::claimPendingExperience);
        if (pending == 0) return;
        ScheduleUtility.nextTick(() -> {
            if (!player.isOnline()) {
                runAsync(player, () -> updateStats(player.getUuid(), stats -> {
                    stats.restorePendingExperience(pending);
                    return null;
                }));
                return;
            }
            player.getExperienceHandler().addExperience(pending);
            player.sendMessage(Text.of("<a>Your Atlas verdict was accurate! You earned <3>+{} Hypixel Experience<a>!",
                    String.format("%,d", pending)));
        });
    }

    public static AtlasStats getStats(UUID playerUuid) {
        MongoCollection<Document> collection = MongoConnection.collection(STATS_COLLECTION);
        if (collection == null) return FALLBACK_STATS.computeIfAbsent(playerUuid, AtlasStats::empty);
        Document stats = collection.find(Filters.eq("_id", playerUuid.toString())).first();
        return stats == null ? AtlasStats.empty(playerUuid) : AtlasStats.fromDocument(stats);
    }

    private static <T> T updateStats(UUID playerUuid, Function<AtlasStats, T> update) {
        MongoCollection<Document> collection = MongoConnection.collection(STATS_COLLECTION);
        if (collection == null) {
            AtlasStats stats = FALLBACK_STATS.computeIfAbsent(playerUuid, AtlasStats::empty);
            synchronized (stats) {
                return update.apply(stats);
            }
        }
        var id = Filters.eq("_id", playerUuid.toString());
        collection.updateOne(id, new Document("$setOnInsert", AtlasStats.empty(playerUuid).toDocument()),
                new UpdateOptions().upsert(true));
        // Compare the revision so a concurrent verdict, resolution, or XP claim cannot overwrite the update.
        while (true) {
            Document current = collection.find(id).first();
            var revision = current.containsKey("revision") ? Filters.eq("revision", current.get("revision"))
                    : Filters.exists("revision", false);
            AtlasStats stats = AtlasStats.fromDocument(current);
            T result = update.apply(stats);
            Document replacement = stats.toDocument().append("revision", current.getLong("revision") == null
                    ? 1L : current.getLong("revision") + 1);
            if (collection.replaceOne(Filters.and(id, revision), replacement).getMatchedCount() == 1) return result;
        }
    }

    public static void sendToAtlasCase(HypixelPlayer player, AtlasCase atlasCase) {
        sendToAtlasCase(player, atlasCase, false);
    }

    public static void sendToAtlasCase(HypixelPlayer player, AtlasCase atlasCase, boolean staffReview) {
        if (!player.isOnline()) return;
        if (atlasCase.resolved() || atlasCase.suspectUuid().equals(player.getUuid())
                || (!staffReview && atlasCase.hasReviewed(player.getUuid()))) {
            player.sendMessage(Text.of("<c>This Atlas case is no longer available for review."));
            return;
        }
        startReview(player.getUuid(), atlasCase, staffReview);

        BiConsumer<HypixelPlayer, AtlasCase> localLauncher = replayServerLauncher;
        if (localLauncher != null) {
            ScheduleUtility.nextTick(() -> localLauncher.accept(player, atlasCase));
            return;
        }
        ProxyService replayService = new ProxyService(ServiceType.REPLAY);
        var request = new ChooseReplayProtocolObject.ChooseReplayMessage(
                player.getUuid(),
                atlasCase.replayId().toString(),
                null,
                atlasCase.caseId()
        );
        replayService.<ChooseReplayProtocolObject.ChooseReplayMessage, ChooseReplayProtocolObject.ChooseReplayResponse>handleRequest(request)
                .orTimeout(10, TimeUnit.SECONDS)
                .whenComplete((response, failure) -> runAsync(player, () -> {
                    Review review = getReview(player.getUuid());
                    if (review == null || !review.caseId().equals(atlasCase.caseId())) return;
                    if (failure != null || response.error() || !player.isOnline()) {
                        clearActiveReview(player.getUuid(), atlasCase.caseId());
                        if (player.isOnline()) player.sendMessage(Text.of("<c>Failed to load the Atlas replay from the Replay Service."));
                        return;
                    }
                    ScheduleUtility.nextTick(() -> {
                        if (!player.isOnline()) return;
                        player.sendTo(ServerType.REPLAY_VIEWER);
                    });
                }));
    }
}
