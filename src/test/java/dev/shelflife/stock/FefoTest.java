package dev.shelflife.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class FefoTest {

    static Batch batch(long id, String expires, String received, int left) {
        return new Batch(id, "MILK", "L" + id, LocalDate.parse(expires), Instant.parse(received), Math.max(left, 1), left);
    }

    static List<String> taken(Fefo.Result result) {
        return ((Fefo.Taken) result).allocations().stream()
                .map(a -> a.batch().lot() + "x" + a.units())
                .toList();
    }

    @Test
    void theBatchThatExpiresFirstGoesFirst() {
        var batches = List.of(
                batch(1, "2027-03-01", "2027-01-01T08:00:00Z", 5),
                batch(2, "2027-02-01", "2027-01-02T08:00:00Z", 5),
                batch(3, "2027-02-15", "2027-01-03T08:00:00Z", 5));
        assertThat(taken(Fefo.allocate(batches, 3, b -> true))).containsExactly("L2x3");
    }

    @Test
    void aPickSpansBatchesInOrder() {
        var batches = List.of(
                batch(1, "2027-03-01", "2027-01-01T08:00:00Z", 5),
                batch(2, "2027-02-01", "2027-01-02T08:00:00Z", 2),
                batch(3, "2027-02-15", "2027-01-03T08:00:00Z", 4));
        assertThat(taken(Fefo.allocate(batches, 8, b -> true))).containsExactly("L2x2", "L3x4", "L1x2");
    }

    @Test
    void theSameDateGoesByReceiptThenById() {
        var batches = List.of(
                batch(9, "2027-02-01", "2027-01-05T08:00:00Z", 1),
                batch(7, "2027-02-01", "2027-01-02T08:00:00Z", 1),
                batch(4, "2027-02-01", "2027-01-05T08:00:00Z", 1));
        assertThat(taken(Fefo.allocate(batches, 3, b -> true))).containsExactly("L7x1", "L4x1", "L9x1");
    }

    @Test
    void batchesThatMayNotBePickedAndEmptyOnesAreSkipped() {
        var batches = List.of(
                batch(1, "2027-01-01", "2026-12-01T08:00:00Z", 5),
                batch(2, "2027-01-10", "2026-12-02T08:00:00Z", 0),
                batch(3, "2027-01-20", "2026-12-03T08:00:00Z", 5));
        assertThat(taken(Fefo.allocate(batches, 2, b -> b.id() != 1))).containsExactly("L3x2");
    }

    @Test
    void tooFewUnitsTakeNothingAndSayHowManyThereAre() {
        var batches = List.of(
                batch(1, "2027-01-01", "2026-12-01T08:00:00Z", 2),
                batch(2, "2027-01-10", "2026-12-02T08:00:00Z", 3));
        assertThat(Fefo.allocate(batches, 6, b -> true)).isEqualTo(new Fefo.Shortfall(5));
        assertThat(Fefo.allocate(List.of(), 1, b -> true)).isEqualTo(new Fefo.Shortfall(0));
    }

    @Test
    void anExactMatchEmptiesEveryBatch() {
        var batches = List.of(batch(1, "2027-01-01", "2026-12-01T08:00:00Z", 2), batch(2, "2027-01-02", "2026-12-01T08:00:00Z", 3));
        assertThat(taken(Fefo.allocate(batches, 5, b -> true))).containsExactly("L1x2", "L2x3");
    }

    @Test
    void zeroOrFewerUnitsAreRefused() {
        assertThatThrownBy(() -> Fefo.allocate(List.of(), 0, b -> true)).isInstanceOf(IllegalArgumentException.class);
    }
}
