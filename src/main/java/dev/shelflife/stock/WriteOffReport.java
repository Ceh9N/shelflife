package dev.shelflife.stock;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Write-offs between two warehouse days, both included. */
public record WriteOffReport(
        LocalDate from, LocalDate to, long units, Map<WriteOffReason, Long> byReason, Map<String, Long> bySku,
        List<WriteOff> writeOffs) {

    public WriteOffReport {
        byReason = Map.copyOf(byReason);
        bySku = Map.copyOf(bySku);
        writeOffs = List.copyOf(writeOffs);
    }
}
