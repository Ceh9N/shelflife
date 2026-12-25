package dev.shelflife.stock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * First expired, first out. Takes units from the batch that expires first. Batches with the
 * same expiry date go in the order they were received, then by id, so the result never
 * depends on how the batches happen to be stored.
 */
public final class Fefo {

    public static final Comparator<Batch> ORDER = Comparator.comparing(Batch::expiresOn)
            .thenComparing(Batch::receivedAt)
            .thenComparingLong(Batch::id);

    private Fefo() {}

    public sealed interface Result permits Taken, Shortfall {}

    /** Units taken from each batch, in FEFO order. */
    public record Taken(List<Allocation> allocations) implements Result {}

    /** Not enough units can be picked. Nothing was taken. */
    public record Shortfall(long available) implements Result {}

    public record Allocation(Batch batch, int units) {}

    /**
     * Takes {@code units} from the batches that {@code pickable} allows, or nothing at all.
     * A partial pick is never made: the caller decides what to do with a shortfall.
     */
    public static Result allocate(Collection<Batch> batches, int units, Predicate<Batch> pickable) {
        if (units <= 0) {
            throw new IllegalArgumentException("units must be positive");
        }
        List<Batch> usable = batches.stream()
                .filter(b -> b.left() > 0)
                .filter(pickable)
                .sorted(ORDER)
                .toList();
        long available = usable.stream().mapToLong(Batch::left).sum();
        if (available < units) {
            return new Shortfall(available);
        }
        List<Allocation> taken = new ArrayList<>();
        int needed = units;
        for (Batch batch : usable) {
            if (needed == 0) {
                break;
            }
            int take = Math.min(needed, batch.left());
            taken.add(new Allocation(batch, take));
            needed -= take;
        }
        return new Taken(List.copyOf(taken));
    }
}
