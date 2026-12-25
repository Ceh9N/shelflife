package dev.shelflife.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import dev.shelflife.DatabaseTest;
import dev.shelflife.TestClock;
import dev.shelflife.TestData;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@DatabaseTest
class StockServiceTest {

    @Autowired StockService stock;
    @Autowired TestClock clock;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        TestData.clean(jdbc);
        clock.set("2027-01-05T09:00:00Z"); // the warehouse is in Amsterdam
    }

    static LocalDate day(String date) {
        return LocalDate.parse(date);
    }

    @Test
    void aPickTakesFromTheEarliestBatchesAndLeavesTheRest() {
        var late = stock.receive("milk", "A", day("2027-01-20"), 10);
        var early = stock.receive("MILK", "B", day("2027-01-08"), 4);
        Pick pick = stock.pick("Milk", 6);
        assertThat(pick.lines()).extracting(Pick.Line::lot, Pick.Line::units).containsExactly(tuple("B", 4), tuple("A", 2));
        assertThat(pick.warehouseDay()).isEqualTo(day("2027-01-05"));
        assertThat(pick.pickedAt()).isEqualTo(clock.instant());
        assertThat(stock.batch(early.id()).left()).isZero();
        assertThat(stock.batch(late.id()).left()).isEqualTo(8);
        assertThat(stock.pickById(pick.id())).isEqualTo(pick);
    }

    @Test
    void aReceivedBatchIsStoredAsGiven() {
        var batch = stock.receive(" milk-1 ", " L/24.12 ", day("2027-01-20"), 7);
        assertThat(stock.batch(batch.id())).isEqualTo(batch);
        assertThat(batch).extracting(Batch::sku, Batch::lot, Batch::received, Batch::left, Batch::receivedAt)
                .containsExactly("MILK-1", "L/24.12", 7, 7, clock.instant());
    }

    @Test
    void anExpiredBatchIsNeverPicked() {
        stock.receive("MILK", "OLD", day("2027-01-04"), 50);
        stock.receive("MILK", "NEW", day("2027-01-09"), 3);
        assertThatThrownBy(() -> stock.pick("MILK", 4)).isInstanceOfSatisfying(StockException.class, e -> {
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
        assertThat(jdbc.sql("SELECT count(*) FROM pick").query(Long.class).single()).isZero();
    }

    @Test
    void stockListsBatchesWithUnitsInPickOrder() {
        stock.receive("MILK", "A", day("2027-01-20"), 2);
        stock.receive("MILK", "B", day("2027-01-01"), 2);
        stock.receive("MILK", "C", day("2027-01-06"), 1);
        stock.receive("BREAD", "D", day("2027-01-06"), 1);
        stock.pick("MILK", 1);
        assertThat(stock.stock("milk").batches())
                .extracting(e -> e.batch().lot(), Stock.Entry::status, Stock.Entry::daysLeft)
                .containsExactly(tuple("B", BatchStatus.EXPIRED, -4L), tuple("A", BatchStatus.PICKABLE, 15L));
    }

    @Test
    void unknownBatchesAndPicksAreNotFound() {
        assertThatThrownBy(() -> stock.batch(99)).hasMessage("Batch 99 does not exist.");
        assertThatThrownBy(() -> stock.pickById(99)).hasMessage("Pick 99 does not exist.");
    }

    @Test
    void manyPickersAtOnceNeverTakeTheSameUnits() throws Exception {
        for (int i = 1; i <= 5; i++) {
            stock.receive("MILK", "L" + i, day("2027-01-1" + i), 2);
        }
        int pickers = 16;
        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(pickers)) {
            for (int i = 0; i < pickers; i++) {
                int units = 1 + i % 3; // picks of 1 to 3 units span batches
                Callable<Integer> pick = () -> {
                    start.await();
                    try {
                        return stock.pick("MILK", units).units();
                    } catch (StockException e) {
                        return 0;
                    }
                };
                results.add(pool.submit(pick));
            }
            start.countDown();
        }
        int taken = 0;
        for (var r : results) {
            taken += r.get();
        }
        long left = jdbc.sql("SELECT sum(units_left) FROM batch").query(Long.class).single();
        long lines = jdbc.sql("SELECT sum(units) FROM pick_line").query(Long.class).single();
        assertThat((long) taken).isEqualTo(lines).isEqualTo(10 - left);
        assertThat(taken).isGreaterThanOrEqualTo(8); // a pick fails only when it is bigger than what is left
    }
}
