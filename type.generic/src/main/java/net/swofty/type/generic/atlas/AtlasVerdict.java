package net.swofty.type.generic.atlas;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public enum AtlasVerdict {
    EVIDENT_WITHOUT_DOUBT("Evident Without Doubt", "<c>Evident Without Doubt"),
    INSUFFICIENT_EVIDENCE("Insufficient Evidence", "<a>Insufficient Evidence");

    private final String displayName;
    private final String coloredName;

    AtlasVerdict(String displayName, String coloredName) {
        this.displayName = displayName;
        this.coloredName = coloredName;
    }

    public String displayName() {
        return displayName;
    }

    public String coloredName() {
        return coloredName;
    }

    @Nullable
    public static AtlasVerdict fromInput(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "EVIDENT", "EVIDENT_WITHOUT_DOUBT", "CHEATING", "HACKING", "GUILTY", "ACCEPT", "BAN" -> EVIDENT_WITHOUT_DOUBT;
            case "INSUFFICIENT", "INSUFFICIENT_EVIDENCE", "NOT_ENOUGH_EVIDENCE", "INNOCENT", "LEGIT", "DENY" -> INSUFFICIENT_EVIDENCE;
            default -> null;
        };
    }
}
