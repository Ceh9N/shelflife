package dev.shelflife.stock;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Batches and picks in PostgreSQL. A pick locks the product's batches in FEFO order, so
 * two picks, on one replica or two, never take the same units, and always lock in the same
 * order, so they cannot deadlock.
 */
@Service
public class StockService {

    private static final String BATCH = "id, sku, lot, expires_on, received_at, received, units_left";

    private final JdbcClient jdbc;
    private final ExpiryRules rules;

    public StockService(JdbcClient jdbc, ExpiryRules rules) {
        this.jdbc = jdbc;
        this.rules = rules;
    }

    public ExpiryRules rules() {
        return rules;
    }

    /** SKUs are compared without regard to case and stored in capitals. */
    public static String normalSku(String sku) {
        return sku.strip().toUpperCase(Locale.ROOT);
    }

    @Transactional
    public Batch receive(String sku, String lot, LocalDate expiresOn, int units) {
        return jdbc.sql("""
                        INSERT INTO batch (sku, lot, expires_on, received_at, received, units_left)
                        VALUES (:sku, :lot, :expiresOn, :now, :units, :units)
                        RETURNING %s""".formatted(BATCH))
                .param("sku", normalSku(sku))
                .param("lot", lot.strip())
                .param("expiresOn", expiresOn)
                .param("now", OffsetDateTime.ofInstant(rules.now(), ZoneOffset.UTC))
                .param("units", units)
                .query(StockService::batch)
                .single();
    }

    @Transactional(readOnly = true)
    public Batch batch(long id) {
        return jdbc.sql("SELECT " + BATCH + " FROM batch WHERE id = ?")
                .param(id)
                .query(StockService::batch)
                .optional()
                .orElseThrow(() -> StockException.notFound("Batch", id));
    }

    @Transactional(readOnly = true)
    public Stock stock(String sku) {
        String wanted = normalSku(sku);
        LocalDate today = rules.today();
        List<Stock.Entry> entries = jdbc.sql("""
                        SELECT %s FROM batch
                        WHERE sku = ? AND units_left > 0
                        ORDER BY expires_on, received_at, id""".formatted(BATCH))
                .param(wanted)
                .query(StockService::batch)
                .list()
                .stream()
                .map(b -> new Stock.Entry(b, rules.status(b, today), rules.daysLeft(b, today)))
                .toList();
        return new Stock(wanted, today, entries);
    }

    /** Takes units first-expired-first-out, or refuses the whole pick if there are too few. */
    @Transactional
    public Pick pick(String sku, int units) {
        String wanted = normalSku(sku);
        LocalDate today = rules.today();
        List<Batch> own = jdbc.sql("""
                        SELECT %s FROM batch
                        WHERE sku = ? AND units_left > 0
                        ORDER BY expires_on, received_at, id
                        FOR UPDATE""".formatted(BATCH))
                .param(wanted)
                .query(StockService::batch)
                .list();
        Fefo.Result result = Fefo.allocate(own, units, b -> rules.status(b, today) == BatchStatus.PICKABLE);
        if (result instanceof Fefo.Shortfall(long available)) {
            throw new StockException(
                    StockException.Kind.CONFLICT,
                    "not_enough_stock",
                    "Only " + available + " of " + units + " units of " + wanted + " can be picked today.",
                    Map.of("available", available));
        }
        OffsetDateTime now = OffsetDateTime.ofInstant(rules.now(), ZoneOffset.UTC);
        long pickId = jdbc.sql("""
                        INSERT INTO pick (sku, units, picked_at, warehouse_day)
                        VALUES (?, ?, ?, ?) RETURNING id""")
                .params(wanted, units, now, today)
                .query(Long.class)
                .single();
        int position = 0;
        for (Fefo.Allocation a : ((Fefo.Taken) result).allocations()) {
            jdbc.sql("UPDATE batch SET units_left = units_left - ? WHERE id = ?")
                    .params(a.units(), a.batch().id())
                    .update();
            jdbc.sql("INSERT INTO pick_line (pick_id, batch_id, position, units) VALUES (?, ?, ?, ?)")
                    .params(pickId, a.batch().id(), ++position, a.units())
                    .update();
        }
        return pickById(pickId);
    }

    @Transactional(readOnly = true)
    public Pick pickById(long id) {
        var head = jdbc.sql("SELECT id, sku, units, picked_at, warehouse_day FROM pick WHERE id = ?")
                .param(id)
                .query((rs, n) -> new Pick(
                        rs.getLong("id"),
                        rs.getString("sku"),
                        rs.getInt("units"),
                        rs.getObject("picked_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("warehouse_day", LocalDate.class),
                        List.of()))
                .optional()
                .orElseThrow(() -> StockException.notFound("Pick", id));
        List<Pick.Line> lines = jdbc.sql("""
                        SELECT l.batch_id, b.lot, b.expires_on, l.units
                        FROM pick_line l JOIN batch b ON b.id = l.batch_id
                        WHERE l.pick_id = ? ORDER BY l.position""")
                .param(id)
                .query((rs, n) -> new Pick.Line(
                        rs.getLong("batch_id"),
                        rs.getString("lot"),
                        rs.getObject("expires_on", LocalDate.class),
                        rs.getInt("units")))
                .list();
        return new Pick(head.id(), head.sku(), head.units(), head.pickedAt(), head.warehouseDay(), lines);
    }

    private static Batch batch(ResultSet rs, int row) throws SQLException {
        return new Batch(
                rs.getLong("id"),
                rs.getString("sku"),
                rs.getString("lot"),
                rs.getObject("expires_on", LocalDate.class),
                rs.getObject("received_at", OffsetDateTime.class).toInstant(),
                rs.getInt("received"),
                rs.getInt("units_left"));
    }
}
