package dev.shelflife.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.shelflife.DatabaseTest;
import dev.shelflife.TestData;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The database refuses what the API would refuse, even when the API is bypassed. */
@DatabaseTest
class SchemaTest {

    @Autowired JdbcClient jdbc;
    @Autowired StockService stock;

    @BeforeEach
    void setUp() {
        TestData.clean(jdbc);
    }

    int insert(String sku, String lot, int received, int left) {
        return jdbc.sql("""
                        INSERT INTO batch (sku, lot, expires_on, received_at, received, units_left)
                        VALUES (?, ?, DATE '2027-02-01', now(), ?, ?)""")
                .params(sku, lot, received, left)
                .update();
    }

    @Test
    void theMigrationsRan() {
        assertThat(jdbc.sql("SELECT max(version) FROM flyway_schema_history WHERE success")
                        .query(String.class)
                        .single())
                .isEqualTo("2");
    }

    @Test
    void aValidBatchIsAccepted() {
        assertThat(insert("MILK-1", "L 24/12.a", 5, 5)).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "lower-case sku, milk, A, 5, 5, batch_sku_format",
        "sku with a space, MILK 1, A, 5, 5, batch_sku_format",
        "lot starting with a dash, MILK, -A, 5, 5, batch_lot_format",
        "nothing received, MILK, A, 0, 0, batch_received_range",
        "more left than received, MILK, A, 5, 6, batch_units_left_range",
        "fewer than none left, MILK, A, 5, -1, batch_units_left_range",
    })
    void aBatchTheApiWouldRefuseIsRefused(String name, String sku, String lot, int received, int left, String check) {
        assertThatThrownBy(() -> insert(sku, lot, received, left)).hasMessageContaining(check);
    }

    @Test
    void onlyKnownReasonsAreStored() {
        insert("MILK", "A", 5, 5);
        assertThatThrownBy(() -> jdbc.sql("UPDATE batch SET blocked_reason = 'lost'").update())
                .hasMessageContaining("batch_blocked_reason_known");
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO write_off (batch_id, units, reason, written_off_at, warehouse_day)
                        SELECT id, 1, 'stolen', now(), current_date FROM batch""").update())
                .hasMessageContaining("write_off_reason_known");
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO batch_block (batch_id, blocked, reason, at)
                        SELECT id, true, NULL, now() FROM batch""").update())
                .hasMessageContaining("batch_block_reason_when_blocked");
    }

    @Test
    void blocksAndWriteOffsAreNeverChanged() {
        var batch = stock.receive("MILK", "A", LocalDate.parse("2027-02-01"), 5);
        stock.block(batch.id(), BlockReason.DAMAGED);
        stock.writeOff(batch.id(), 1, WriteOffReason.DAMAGED);
        assertThatThrownBy(() -> jdbc.sql("UPDATE batch_block SET reason = 'recall'").update())
                .hasMessageContaining("never changed");
        assertThatThrownBy(() -> jdbc.sql("UPDATE write_off SET units = 2").update())
                .hasMessageContaining("never changed");
    }

    @Test
    void picksAreNeverChangedOrRemoved() {
        stock.receive("MILK", "A", LocalDate.parse("2027-02-01"), 5);
        long id = stock.pick("MILK", 2).id();
        assertThatThrownBy(() -> jdbc.sql("UPDATE pick SET units = 1 WHERE id = ?").param(id).update())
                .hasMessageContaining("never changed");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM pick_line WHERE pick_id = ?").param(id).update())
                .hasMessageContaining("never changed");
        assertThat(stock.pickById(id).units()).isEqualTo(2);
    }
}
