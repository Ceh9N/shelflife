package dev.shelflife.stock;

import java.util.Locale;

/** Why a batch is held back from picking. The list is an assumption, see docs/RULES.md. */
public enum BlockReason {
    DAMAGED,
    RECALL,
    QUALITY_HOLD;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static BlockReason of(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
