package dev.shelflife.stock;

import java.util.Locale;

/** Why units were removed from stock. The list is an assumption, see docs/RULES.md. */
public enum WriteOffReason {
    /** Only for a batch whose expiry date has passed. */
    EXPIRED,
    DAMAGED,
    RECALL;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static WriteOffReason of(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
