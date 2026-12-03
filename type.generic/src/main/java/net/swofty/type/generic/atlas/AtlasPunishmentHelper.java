package net.swofty.type.generic.atlas;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import net.swofty.commons.ServiceType;
import net.swofty.commons.protocol.objects.punishment.PunishPlayerServiceProtocol;
import net.swofty.commons.punishment.PunishmentReason;
import net.swofty.commons.punishment.PunishmentTag;
import net.swofty.commons.punishment.PunishmentType;
import net.swofty.commons.punishment.template.BanType;
import net.swofty.commons.text.Text;
import net.swofty.proxyapi.ProxyService;
import net.swofty.type.generic.data.mongodb.MongoConnection;
import net.swofty.type.generic.user.HypixelPlayer;
import org.bson.Document;
import org.jetbrains.annotations.Nullable;
import org.tinylog.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class AtlasPunishmentHelper {
    private static final String OFFENSE_COLLECTION = "atlas_offense_history";
    private static final long DAY_MILLIS = TimeUnit.DAYS.toMillis(1);
    private static final Map<UUID, Integer> FALLBACK_OFFENSES = new ConcurrentHashMap<>();

    private AtlasPunishmentHelper() {
    }

    @Nullable
    public static BanType parseBanType(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            return BanType.valueOf(normalized);
        } catch (IllegalArgumentException ignored) {
        }
        for (BanType type : BanType.values()) {
            if (type.getShortName() != null && type.getShortName().equalsIgnoreCase(raw.trim())) {
                return type;
            }
            if (type.getAliases() != null) {
                for (String alias : type.getAliases()) {
                    if (alias.equalsIgnoreCase(raw.trim())) {
                        return type;
                    }
                }
            }
        }
        return null;
    }

    public static BanType resolveBanType(AtlasCase atlasCase, @Nullable String overrideBanType) {
        BanType parsed = parseBanType(overrideBanType);
        if (parsed != null) {
            return parsed;
        }
        String reason = atlasCase.reason() == null ? "" : atlasCase.reason().toLowerCase(Locale.ROOT);
        if (reason.contains("grief")) {
            return BanType.TEAM_GRIEFING;
        }
        if (reason.contains("cross") || reason.contains("team")) {
            return BanType.CROSS_TEAMING;
        }
        if (reason.contains("boost")) {
            return BanType.STATS_BOOSTING;
        }
        if (reason.contains("exploit") || reason.contains("f3+s") || reason.contains("bug")) {
            return BanType.EXPLOITING;
        }
        return BanType.BLACKLISTED_MODIFICATIONS;
    }

    public static long durationMillisForOffense(BanType banType, int offenseNumber) {
        int clamped = Math.max(1, offenseNumber);
        if (banType == BanType.CROSS_TEAMING || banType == BanType.TEAM_GRIEFING) {
            return switch (clamped) {
                case 1 -> 7L * DAY_MILLIS;
                case 2 -> 14L * DAY_MILLIS;
                case 3 -> 30L * DAY_MILLIS;
                case 4 -> 90L * DAY_MILLIS;
                case 5 -> 180L * DAY_MILLIS;
                case 6 -> 360L * DAY_MILLIS;
                default -> -1L;
            };
        }
        // Current Hypixel scale for Blacklisted Modifications / Exploiting / Stats Boosting:
        // 1st: 30d -> 2nd: 90d -> 3rd: 180d -> 4th: 360d -> 5th+: Permanent
        return switch (clamped) {
            case 1 -> 30L * DAY_MILLIS;
            case 2 -> 90L * DAY_MILLIS;
            case 3 -> 180L * DAY_MILLIS;
            case 4 -> 360L * DAY_MILLIS;
            default -> -1L;
        };
    }

    public static int getOffenseCount(UUID playerUuid) {
        MongoCollection<Document> col = MongoConnection.collection(OFFENSE_COLLECTION);
        if (col != null) {
            Document doc = col.find(Filters.eq("_id", playerUuid.toString())).first();
            return doc != null ? doc.getInteger("offenses", 0) : 0;
        }
        return FALLBACK_OFFENSES.getOrDefault(playerUuid, 0);
    }

    static boolean punishForResolvedCase(HypixelPlayer staff, AtlasCase atlasCase, BanType banType) {
        UUID suspect = atlasCase.suspectUuid();
        String caseId = atlasCase.caseId().toString();
        MongoCollection<Document> collection = MongoConnection.collection(OFFENSE_COLLECTION);
        var suspectFilter = Filters.eq("_id", suspect.toString());
        if (collection != null && collection.find(Filters.and(suspectFilter, Filters.eq("history.caseId", caseId))).first() != null) {
            return true;
        }

        long now = System.currentTimeMillis();
        Document history = collection == null ? null : collection.find(suspectFilter).first();
        int prior = collection == null ? FALLBACK_OFFENSES.getOrDefault(suspect, 0)
                : history == null ? 0 : history.getInteger("offenses", 0);
        Long lastOffenseAt = history == null ? null : history.getLong("lastOffenseAt");
        if (prior > 0 && lastOffenseAt != null && now - lastOffenseAt >= 365L * DAY_MILLIS) prior--;
        int offense = prior + 1;
        long duration = durationMillisForOffense(banType, offense);
        long expiresAt = duration > 0 ? now + duration : -1L;

        var message = new PunishPlayerServiceProtocol.PunishPlayerMessage(
                suspect, PunishmentType.BAN.name(), new PunishmentReason(banType), staff.getUuid(),
                new ArrayList<>(List.of(PunishmentTag.PLAYER_REPORT)), expiresAt);
        var punishmentService = new ProxyService(ServiceType.PUNISHMENT);
        PunishPlayerServiceProtocol.PunishPlayerResponse response;
        try {
            response = punishmentService
                    .<PunishPlayerServiceProtocol.PunishPlayerMessage, PunishPlayerServiceProtocol.PunishPlayerResponse>handleRequest(message)
                    .orTimeout(5, TimeUnit.SECONDS).join();
        } catch (Exception exception) {
            Logger.warn(exception, "Atlas punishment request failed for case {}", caseId);
            staff.sendMessage(Text.of("<c>Could not reach the punishment service. Retry with /atlas accept {}.", caseId));
            return false;
        }
        if (!response.success()) {
            if (response.errorCode() == PunishPlayerServiceProtocol.ErrorCode.ALREADY_PUNISHED) {
                staff.sendMessage(Text.of("<e>{} <7>already has an active ban (<f>#{}<7>).",
                        atlasCase.suspectName(), response.errorMessage()));
            } else {
                staff.sendMessage(Text.of("<c>Failed to issue ban: {}", response.errorMessage()));
            }
            return false;
        }

        if (collection == null) {
            FALLBACK_OFFENSES.put(suspect, offense);
        } else {
            var entry = new Document("caseId", caseId)
                    .append("banType", banType.name())
                    .append("offense", offense)
                    .append("durationMillis", duration)
                    .append("timestamp", now)
                    .append("punishmentId", response.punishmentId());
            collection.updateOne(suspectFilter, Updates.combine(
                    Updates.set("username", atlasCase.suspectName()),
                    Updates.max("lastOffenseAt", now),
                    Updates.set("offenses", offense),
                    Updates.push("history", entry)), new UpdateOptions().upsert(true));
        }
        staff.sendMessage(Text.of("<a>Issued <c>{} ban <a>to <e>{} <7>(Reason: <f>{}<7>, Offense #{}, Ban ID: <f>#{}<7>)",
                formatDuration(duration), atlasCase.suspectName(), banType.getReason(), offense, response.punishmentId()));
        return true;
    }

    public static String formatDuration(long durationMillis) {
        if (durationMillis <= 0) {
            return "Permanent";
        }
        long days = TimeUnit.MILLISECONDS.toDays(durationMillis);
        return days + "d";
    }
}
