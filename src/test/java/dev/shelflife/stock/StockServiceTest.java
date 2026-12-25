package dev.shelflife.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.shelflife.TestClock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class StockServiceTest {

    final TestClock clock = new TestClock("2027-01-05T09:00:00Z");
    final StockService stock = new StockService(new ExpiryRules(clock, ZoneId.of("Europe/Amsterdam"), 0));

    static LocalDate day(String date) {
        return LocalDate.parse(date);
    }

    @Test
    void aPickTakesFromTheEarliestBatchesAndLeavesTheRest() {
        var late = stock.receive("milk", "A", day("2027-01-20"), 10);
        var early = stock.receive("MILK", "B", day("2027-01-08"), 4);
        Pick pick = stock.pick("Milk", 6);
        assertThat(pick.lines()).extracting(Pick.Line::lot, Pick.Line::units)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("B", 4), org.assertj.core.groups.Tuple.tuple("A", 2));
        assertThat(pick.warehouseDay()).isEqualTo(day("2027-01-05"));
        assertThat(stock.batch(early.id()).left()).isZero();
        assertThat(stock.batch(late.id()).left()).isEqualTo(8);
        assertThat(stock.pickById(pick.id())).isEqualTo(pick);
    }

    @Test
    void anExpiredBatchIsNeverPicked() {
        stock.receive("MILK", "OLD", day("2027-01-04"), 50);
        stock.receive("MILK", "NEW", day("2027-01-09"), 3);
        assertThatThrownBy(() -> stock.pick("MILK", 4))
                .isInstanceOfSatisfying(StockException.class, e -> {
                    assertThat(e.code()).isEqualTo("not_enough_stock");
                    assertThat(e.details()).containsEntry("available", 3L);
                });
        assertThat(stock.pick("MILK", 3).lines()).extracting(Pick.Line::lot).containsExactly("NEW");
    }

    @Test
    void aBatchExpiresWhenTheWarehouseDayEnds() {
        stock.receive("MILK", "TODAY", day("2027-01-05"), 5);
        assertThat(stock.stock("MILK").units(BatchStatus.PICKABLE)).isEqualTo(5);
        clock.set("2027-01-05T23:00:00Z"); // midnight in Amsterdam
        assertThat(stock.stock("MILK").units(BatchStatus.EXPIRED)).isEqualTo(5);
        assertThatThrownBy(() -> stock.pick("MILK", 1)).isInstanceOf(StockException.class);
    }

    @Test
    void aRefusedPickChangesNothing() {
        var batch = stock.receive("MILK", "A", day("2027-01-20"), 2);
        assertThatThrownBy(() -> stock.pick("MILK", 3)).isInstanceOf(StockException.class);
        assertThat(stock.batch(batch.id()).left()).isEqualTo(2);
    }

    @Test
    void stockListsBatchesWithUnitsInPickOrder() {
        stock.receive("MILK", "A", day("2027-01-20"), 2);
        stock.receive("MILK", "B", day("2027-01-01"), 2);
        stock.receive("MILK", "C", day("2027-01-06"), 1);
        stock.receive("BREAD", "D", day("2027-01-06"), 1);
        stock.pick("MILK", 1);
        Stock milk = stock.stock("milk");
        assertThat(milk.batches()).extracting(e -> e.batch().lot(), Stock.Entry::status, Stock.Entry::daysLeft)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("B", BatchStatus.EXPIRED, -4L),
                        org.assertj.core.groups.Tuple.tuple("A", BatchStatus.PICKABLE, 15L));
    }

    @Test
    void unknownBatchesAndPicksAreNotFound() {
        assertThatThrownBy(() -> stock.batch(99)).hasMessage("Batch 99 does not exist.");
        assertThatThrownBy(() -> stock.pickById(99)).hasMessage("Pick 99 does not exist.");
    }

    @Test
    void twoPickersNeverTakeTheSameUnits() throws Exception {
        stock.receive("MILK", "A", day("2027-01-20"), 3);
        stock.receive("MILK", "B", day("2027-01-10"), 2);
        int pickers = 16;
        var start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(pickers)) {
            for (int i = 0; i < pickers; i++) {
                Callable<Boolean> pick = () -> {
                    start.await();
                    try {
                        stock.pick("MILK", 1);
                        return true;
                    } catch (StockException e) {
                        return false;
                    }
                };
                results.add(pool.submit(pick));
            }
            start.countDown();
        }
        long done = 0;
        for (var r : results) {
            done += r.get() ? 1 : 0;
        }
        assertThat(done).isEqualTo(5);
        assertThat(stock.stock("MILK").batches()).isEmpty();
    }
}
