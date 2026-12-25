package dev.shelflife.stock;

import java.time.LocalDate;
import java.util.List;

/** All batches of one product that still have units, in the order they would be picked. */
public record Stock(String sku, LocalDate today, List<Entry> batches) {

    public Stock {
        batches = List.copyOf(batches);
    }

    public record Entry(Batch batch, BatchStatus status, long daysLeft) {}

    public long units(BatchStatus status) {
        return batches.stream().filter(e -> e.status() == status).mapToLong(e -> e.batch().left()).sum();
    }
}
