package dev.shelflife.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.shelflife.TestClock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class ExpiryRulesTest {

    static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");

    static Batch expiring(String date) {
        return new Batch(1, "MILK", "L1", LocalDate.parse(date), Instant.parse("2026-12-01T08:00:00Z"), 10, 10);
    }

    @ParameterizedTest(name = "{0} in {1} is {2}")
    @CsvSource({
        // Winter, UTC+1: the day changes at 23:00 UTC.
        "2026-12-31T22:59:59Z, Europe/Amsterdam, 2026-12-31",
        "2026-12-31T23:00:00Z, Europe/Amsterdam, 2027-01-01",
        // Summer, UTC+2: the day changes at 22:00 UTC.
        "2027-06-30T21:59:59Z, Europe/Amsterdam, 2027-06-30",
        "2027-06-30T22:00:00Z, Europe/Amsterdam, 2027-07-01",
        // The same moment is still the old day in UTC and in New York.
        "2026-12-31T23:30:00Z, UTC, 2026-12-31",
        "2027-01-01T04:30:00Z, America/New_York, 2026-12-31",
    })
    void todayIsTheDateInTheWarehouse(String now, String zone, String today) {
        var rules = new ExpiryRules(new TestClock(now), ZoneId.of(zone), 0);
        assertThat(rules.today()).isEqualTo(LocalDate.parse(today));
    }

    @Test
    void aBatchExpiresAtMidnightInTheWarehouseNotInUtc() {
        var batch = expiring("2026-12-31");
        var clock = new TestClock("2026-12-31T23:30:00Z");
        var amsterdam = new ExpiryRules(clock, AMSTERDAM, 0);
        var utc = new ExpiryRules(clock, ZoneId.of("UTC"), 0);
        assertThat(amsterdam.status(batch, amsterdam.today())).isEqualTo(BatchStatus.EXPIRED);
        assertThat(utc.status(batch, utc.today())).isEqualTo(BatchStatus.PICKABLE);
    }

    @Test
    void theExpiryDateItselfCanBePickedWhenNoDaysAreRequired() {
        var rules = new ExpiryRules(new TestClock("2027-01-10T23:59:00Z"), ZoneId.of("UTC"), 0);
        assertThat(rules.status(expiring("2027-01-10"), rules.today())).isEqualTo(BatchStatus.PICKABLE);
        assertThat(rules.daysLeft(expiring("2027-01-10"), rules.today())).isZero();
        assertThat(rules.status(expiring("2027-01-09"), rules.today())).isEqualTo(BatchStatus.EXPIRED);
    }

    @ParameterizedTest(name = "{0} days left with {1} required: {2}")
    @CsvSource({"3, 3, PICKABLE", "2, 3, TOO_SHORT", "0, 3, TOO_SHORT", "-1, 3, EXPIRED", "10, 3, PICKABLE"})
    void aMinimumOfDaysLeftHoldsBackShortBatches(long daysLeft, int required, BatchStatus expected) {
        var rules = new ExpiryRules(new TestClock("2027-01-10T12:00:00Z"), ZoneId.of("UTC"), required);
        var batch = expiring(LocalDate.parse("2027-01-10").plusDays(daysLeft).toString());
        assertThat(rules.status(batch, rules.today())).isEqualTo(expected);
    }

    @Test
    void aBlockedBatchIsBlockedUnlessItIsEmptyOrExpired() {
        var rules = new ExpiryRules(new TestClock("2027-01-10T12:00:00Z"), ZoneId.of("UTC"), 0);
        var today = rules.today();
        Instant at = Instant.parse("2026-12-01T08:00:00Z");
        var fresh = new Batch(1, "MILK", "L1", LocalDate.parse("2027-02-01"), at, 5, 5, BlockReason.RECALL);
        var expired = new Batch(2, "MILK", "L2", LocalDate.parse("2027-01-09"), at, 5, 5, BlockReason.RECALL);
        var empty = new Batch(3, "MILK", "L3", LocalDate.parse("2027-02-01"), at, 5, 0, BlockReason.RECALL);
        assertThat(rules.status(fresh, today)).isEqualTo(BatchStatus.BLOCKED);
        assertThat(rules.status(expired, today)).isEqualTo(BatchStatus.EXPIRED);
        assertThat(rules.status(empty, today)).isEqualTo(BatchStatus.EMPTY);
    }

    @Test
    void anEmptyBatchIsEmptyWhateverItsDate() {
        var rules = new ExpiryRules(new TestClock("2027-01-10T12:00:00Z"), ZoneId.of("UTC"), 0);
        var empty = new Batch(1, "MILK", "L1", LocalDate.parse("2027-01-01"), Instant.EPOCH, 5, 0);
        assertThat(rules.status(empty, rules.today())).isEqualTo(BatchStatus.EMPTY);
    }

    @Test
    void negativeDaysAreRefused() {
        assertThatThrownBy(() -> new ShelfLifeProperties(AMSTERDAM, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpiryRules(new TestClock("2027-01-01T00:00:00Z"), AMSTERDAM, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
