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
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@DatabaseTest
class BlockAndWriteOffTest {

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

    static String code(Runnable action) {
        try {
            action.run();
        } catch (StockException e) {
            return e.code();
        }
        return "none";
    }

    @Test
    void aBlockedBatchIsSkippedUntilItIsUnblocked() {
        var soon = stock.receive("MILK", "SOON", day("2027-01-08"), 3);
        stock.receive("MILK", "LATER", day("2027-01-20"), 3);
        assertThat(stock.block(soon.id(), BlockReason.DAMAGED).blocked()).isEqualTo(BlockReason.DAMAGED);

        assertThat(stock.pick("MILK", 2).lines()).extracting(Pick.Line::lot).containsExactly("LATER");
        assertThat(code(() -> stock.pick("MILK", 2))).isEqualTo("not_enough_stock");
        assertThat(stock.stock("MILK").units(BatchStatus.BLOCKED)).isEqualTo(3);

        assertThat(stock.unblock(soon.id()).blocked()).isNull();
        assertThat(stock.pick("MILK", 2).lines()).extracting(Pick.Line::lot).containsExactly("SOON");
    }

    @Test
    void blockingTwiceUnblockingWhatIsFreeAndBlockingNothingAreRefused() {
        var batch = stock.receive("MILK", "A", day("2027-01-20"), 2);
        stock.block(batch.id(), BlockReason.RECALL);
        assertThat(code(() -> stock.block(batch.id(), BlockReason.DAMAGED))).isEqualTo("already_blocked");
        stock.unblock(batch.id());
        assertThat(code(() -> stock.unblock(batch.id()))).isEqualTo("not_blocked");
        stock.pick("MILK", 2);
        assertThat(code(() -> stock.block(batch.id(), BlockReason.DAMAGED))).isEqualTo("batch_empty");
        assertThat(code(() -> stock.block(999, BlockReason.DAMAGED))).isEqualTo("not_found");
    }

    @Test
    void everyBlockAndUnblockIsKept() {
        var batch = stock.receive("MILK", "A", day("2027-01-20"), 2);
        stock.block(batch.id(), BlockReason.QUALITY_HOLD);
        clock.set("2027-01-06T10:00:00Z");
        stock.unblock(batch.id());
        stock.block(batch.id(), BlockReason.RECALL);
        assertThat(jdbc.sql("SELECT blocked, reason FROM batch_block WHERE batch_id = ? ORDER BY id")
                        .param(batch.id())
                        .query((rs, n) -> tuple(rs.getBoolean(1), rs.getString(2)))
                        .list())
                .containsExactly(tuple(true, "quality_hold"), tuple(false, null), tuple(true, "recall"));
    }

    @Test
    void anExpiredBatchIsWrittenOffAsExpired() {
        var old = stock.receive("MILK", "OLD", day("2027-01-04"), 6);
        WriteOff w = stock.writeOff(old.id(), 6, WriteOffReason.EXPIRED);
        assertThat(w).extracting(WriteOff::sku, WriteOff::lot, WriteOff::units, WriteOff::reason, WriteOff::warehouseDay)
                .containsExactly("MILK", "OLD", 6, WriteOffReason.EXPIRED, day("2027-01-05"));
        assertThat(w.writtenOffAt()).isEqualTo(clock.instant());
        assertThat(stock.batch(old.id()).left()).isZero();
        assertThat(stock.heldStock()).isEmpty();
    }

    @Test
    void expiredIsRefusedForABatchThatHasNotExpired() {
        var today = stock.receive("MILK", "TODAY", day("2027-01-05"), 4);
        assertThat(code(() -> stock.writeOff(today.id(), 1, WriteOffReason.EXPIRED))).isEqualTo("not_expired");
        clock.set("2027-01-05T23:00:00Z"); // midnight in Amsterdam
        assertThat(stock.writeOff(today.id(), 4, WriteOffReason.EXPIRED).units()).isEqualTo(4);
    }

    @Test
    void partOfABatchCanBeWrittenOffButNotMoreThanIsLeft() {
        var batch = stock.receive("MILK", "A", day("2027-01-20"), 5);
        stock.writeOff(batch.id(), 2, WriteOffReason.DAMAGED);
        assertThat(stock.batch(batch.id()).left()).isEqualTo(3);
        assertThatThrownBy(() -> stock.writeOff(batch.id(), 4, WriteOffReason.DAMAGED))
                .isInstanceOfSatisfying(StockException.class, e -> {
                    assertThat(e.code()).isEqualTo("not_enough_units");
                    assertThat(e.details()).containsEntry("available", 3L);
                });
        assertThat(stock.pick("MILK", 3).units()).isEqualTo(3);
    }

    @Test
    void theReportGroupsByWarehouseDayReasonAndSku() {
        var milk = stock.receive("MILK", "M1", day("2027-01-03"), 10);
        var bread = stock.receive("BREAD", "B1", day("2027-02-01"), 10);
        stock.writeOff(milk.id(), 4, WriteOffReason.EXPIRED); // 5 January
        clock.set("2027-01-05T23:30:00Z"); // 6 January in Amsterdam, still 5 January in UTC
        stock.writeOff(bread.id(), 2, WriteOffReason.DAMAGED);
        stock.writeOff(milk.id(), 1, WriteOffReason.RECALL);
        clock.set("2027-01-08T09:00:00Z");
        stock.writeOff(bread.id(), 3, WriteOffReason.RECALL);

        WriteOffReport fifth = stock.writeOffReport(day("2027-01-05"), day("2027-01-05"));
        assertThat(fifth.units()).isEqualTo(4);
        assertThat(fifth.byReason()).containsOnly(Map.entry(WriteOffReason.EXPIRED, 4L));

        WriteOffReport week = stock.writeOffReport(day("2027-01-04"), day("2027-01-07"));
        assertThat(week.units()).isEqualTo(7);
        assertThat(week.byReason())
                .containsEntry(WriteOffReason.EXPIRED, 4L)
                .containsEntry(WriteOffReason.DAMAGED, 2L)
                .containsEntry(WriteOffReason.RECALL, 1L);
        assertThat(week.bySku()).containsEntry("MILK", 5L).containsEntry("BREAD", 2L);
        assertThat(week.writeOffs()).extracting(WriteOff::warehouseDay)
                .containsExactly(day("2027-01-05"), day("2027-01-06"), day("2027-01-06"));
    }

    @Test
    void aReportNeedsAnOrderedPeriodOfAtMostAYear() {
        assertThat(code(() -> stock.writeOffReport(day("2027-01-05"), day("2027-01-04")))).isEqualTo("invalid_input");
        assertThat(code(() -> stock.writeOffReport(day("2027-01-01"), day("2028-01-02")))).isEqualTo("invalid_input");
        assertThat(stock.writeOffReport(day("2027-01-01"), day("2028-01-01")).units()).isZero(); // 366 days
    }

    @Test
    void heldStockListsExpiredAndBlockedBatchesWithUnits() {
        stock.receive("MILK", "FINE", day("2027-01-20"), 1);
        var blocked = stock.receive("BREAD", "HELD", day("2027-01-25"), 2);
        stock.receive("MILK", "OLD", day("2027-01-02"), 3);
        var gone = stock.receive("EGGS", "GONE", day("2027-01-01"), 1);
        stock.block(blocked.id(), BlockReason.RECALL);
        stock.writeOff(gone.id(), 1, WriteOffReason.EXPIRED);
        assertThat(stock.heldStock())
                .extracting(e -> e.batch().lot(), Stock.Entry::status)
                .containsExactly(tuple("OLD", BatchStatus.EXPIRED), tuple("HELD", BatchStatus.BLOCKED));
    }

    @Test
    void pickingAndWritingOffAtOnceNeverGoBelowZero() throws Exception {
        var batch = stock.receive("MILK", "A", day("2027-01-20"), 10);
        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(12)) {
            for (int i = 0; i < 12; i++) {
                boolean pick = i % 2 == 0;
                Callable<Integer> task = () -> {
                    start.await();
                    try {
                        return pick
                                ? stock.pick("MILK", 1).units()
                                : stock.writeOff(batch.id(), 1, WriteOffReason.DAMAGED).units();
                    } catch (StockException e) {
                        return 0;
                    }
                };
                results.add(pool.submit(task));
            }
            start.countDown();
        }
        int done = 0;
        for (var r : results) {
            done += r.get();
        }
        assertThat(done).isEqualTo(10);
        assertThat(stock.batch(batch.id()).left()).isZero();
    }
}
