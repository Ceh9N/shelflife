package dev.shelflife.stock;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Today's date in the warehouse, and what that means for each batch. */
public final class ExpiryRules {

    private final Clock clock;
    private final ZoneId zone;
    private final int minDaysLeft;

    public ExpiryRules(Clock clock, ZoneId zone, int minDaysLeft) {
        this.clock = Objects.requireNonNull(clock);
        this.zone = Objects.requireNonNull(zone);
        if (minDaysLeft < 0) {
            throw new IllegalArgumentException("minDaysLeft must be 0 or more");
        }
        this.minDaysLeft = minDaysLeft;
    }

    public Instant now() {
        return clock.instant();
    }

    /** The calendar date in the warehouse right now, not in UTC or on the server. */
    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), zone);
    }

    public ZoneId zone() {
        return zone;
    }

    public int minDaysLeft() {
        return minDaysLeft;
    }

    /** Days from today to the expiry date: 0 on the expiry date, negative once expired. */
    public long daysLeft(Batch batch, LocalDate today) {
        return ChronoUnit.DAYS.between(today, batch.expiresOn());
    }

    /** Empty comes first, then expired, which no unblocking can undo, then blocked. */
    public BatchStatus status(Batch batch, LocalDate today) {
        if (batch.left() == 0) {
            return BatchStatus.EMPTY;
        }
        long days = daysLeft(batch, today);
        if (days < 0) {
            return BatchStatus.EXPIRED;
        }
        if (batch.blocked() != null) {
            return BatchStatus.BLOCKED;
        }
        return days < minDaysLeft ? BatchStatus.TOO_SHORT : BatchStatus.PICKABLE;
    }
}
