package dev.shelflife.stock;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Units removed from stock without being picked. Never changed once stored.
 *
 * @param warehouseDay the warehouse's date at the time, which the report groups by
 */
public record WriteOff(
        long id,
        long batchId,
        String sku,
        String lot,
        LocalDate expiresOn,
        int units,
        WriteOffReason reason,
        Instant writtenOffAt,
        LocalDate warehouseDay) {}
