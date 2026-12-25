package dev.shelflife.stock;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Units taken from stock for one request.
 *
 * @param warehouseDay the date in the warehouse when the pick was made, which decided
 *     which batches had expired
 */
public record Pick(long id, String sku, int units, Instant pickedAt, LocalDate warehouseDay, List<Line> lines) {

    public Pick {
        lines = List.copyOf(lines);
    }

    public record Line(long batchId, String lot, LocalDate expiresOn, int units) {}
}
