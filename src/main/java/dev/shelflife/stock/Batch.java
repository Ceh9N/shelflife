package dev.shelflife.stock;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * One delivery of one product with one expiry date.
 *
 * @param expiresOn the last day the goods may be used, a date in the warehouse's calendar
 * @param received units received
 * @param left units still in stock
 * @param blocked why the batch is held back from picking, or null
 */
public record Batch(
        long id,
        String sku,
        String lot,
        LocalDate expiresOn,
        Instant receivedAt,
        int received,
        int left,
        BlockReason blocked) {

    /** A batch that is not blocked. */
    public Batch(long id, String sku, String lot, LocalDate expiresOn, Instant receivedAt, int received, int left) {
        this(id, sku, lot, expiresOn, receivedAt, received, left, null);
    }

    public Batch {
        Objects.requireNonNull(sku);
        Objects.requireNonNull(lot);
        Objects.requireNonNull(expiresOn);
        Objects.requireNonNull(receivedAt);
        if (received <= 0 || left < 0 || left > received) {
            throw new IllegalArgumentException("Batch " + id + " has " + left + " of " + received + " units left");
        }
    }

    Batch take(int units) {
        return new Batch(id, sku, lot, expiresOn, receivedAt, received, left - units, blocked);
    }
}
