package dev.shelflife.stock;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Batches, picks, blocks and write-offs in PostgreSQL. A pick locks the product's batches in FEFO order, so
 * two picks, on one replica or two, never take the same units, and always lock in the same
 * order, so they cannot deadlock. Blocking and writing off lock the one batch they change.
 */
@Service
public class StockService {

    private static final String BATCH = "id, sku, lot, expires_on, received_at, received, units_left, blocked_reason";

    /** The longest period one write-off report covers. */
    public static final int MAX_REPORT_DAYS = 366;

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

    /** Holds a batch back from picking until it is unblocked. */
    @Transactional
    public Batch block(long id, BlockReason reason) {
        Batch batch = lock(id);
        if (batch.left() == 0) {
            throw StockException.conflict("batch_empty", "Batch " + id + " has no units left.");
        }
        if (batch.blocked() != null) {
            throw StockException.conflict("already_blocked", "Batch " + id + " is already blocked: " + batch.blocked().code() + ".");
        }
        jdbc.sql("UPDATE batch SET blocked_reason = ? WHERE id = ?").params(reason.code(), id).update();
        jdbc.sql("INSERT INTO batch_block (batch_id, blocked, reason, at) VALUES (?, true, ?, ?)")
                .params(id, reason.code(), now())
                .update();
        return batch(id);
    }

    @Transactional
    public Batch unblock(long id) {
        Batch batch = lock(id);
        if (batch.blocked() == null) {
            throw StockException.conflict("not_blocked", "Batch " + id + " is not blocked.");
        }
        jdbc.sql("UPDATE batch SET blocked_reason = NULL WHERE id = ?").param(id).update();
        jdbc.sql("INSERT INTO batch_block (batch_id, blocked, reason, at) VALUES (?, false, NULL, ?)")
                .params(id, now())
                .update();
        return batch(id);
    }

    /**
     * Removes units from stock without picking them. "expired" is accepted only for a batch
     * that has expired in the warehouse, so the report can be trusted.
     */
    @Transactional
    public WriteOff writeOff(long id, int units, WriteOffReason reason) {
        Batch batch = lock(id);
        LocalDate today = rules.today();
        if (units > batch.left()) {
            throw new StockException(
                    StockException.Kind.CONFLICT,
                    "not_enough_units",
                    "Batch " + id + " has only " + batch.left() + " units left.",
                    Map.of("available", (long) batch.left()));
        }
        if (reason == WriteOffReason.EXPIRED && rules.daysLeft(batch, today) >= 0) {
            throw StockException.conflict(
                    "not_expired", "Batch " + id + " can be used until " + batch.expiresOn() + ". Choose another reason.");
        }
        jdbc.sql("UPDATE batch SET units_left = units_left - ? WHERE id = ?").params(units, id).update();
        long writeOffId = jdbc.sql("""
                        INSERT INTO write_off (batch_id, units, reason, written_off_at, warehouse_day)
                        VALUES (?, ?, ?, ?, ?) RETURNING id""")
                .params(id, units, reason.code(), now(), today)
                .query(Long.class)
                .single();
        return writeOffs("w.id = ?", List.of(writeOffId)).getFirst();
    }

    /** Write-offs whose warehouse day is between {@code from} and {@code to}, both included. */
    @Transactional(readOnly = true)
    public WriteOffReport writeOffReport(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new StockException(StockException.Kind.INVALID, "invalid_input", "to is before from.", Map.of("field", "to"));
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_REPORT_DAYS) {
            throw new StockException(
                    StockException.Kind.INVALID,
                    "invalid_input",
                    "A report covers at most " + MAX_REPORT_DAYS + " days.",
                    Map.of("field", "to"));
        }
        List<WriteOff> found = writeOffs("w.warehouse_day BETWEEN ? AND ?", List.of(from, to));
        Map<WriteOffReason, Long> byReason = new EnumMap<>(WriteOffReason.class);
        Map<String, Long> bySku = new TreeMap<>();
        for (WriteOff w : found) {
            byReason.merge(w.reason(), (long) w.units(), Long::sum);
            bySku.merge(w.sku(), (long) w.units(), Long::sum);
        }
        long units = found.stream().mapToLong(WriteOff::units).sum();
        return new WriteOffReport(from, to, units, byReason, bySku, found);
    }

    /** Batches with units that cannot be picked because they expired or are blocked. */
    @Transactional(readOnly = true)
    public List<Stock.Entry> heldStock() {
        LocalDate today = rules.today();
        return jdbc.sql("""
                        SELECT %s FROM batch
                        WHERE units_left > 0 AND (expires_on < ? OR blocked_reason IS NOT NULL)
                        ORDER BY expires_on, sku, received_at, id""".formatted(BATCH))
                .param(today)
                .query(StockService::batch)
                .list()
                .stream()
                .map(b -> new Stock.Entry(b, rules.status(b, today), rules.daysLeft(b, today)))
                .toList();
    }

    private Batch lock(long id) {
        return jdbc.sql("SELECT " + BATCH + " FROM batch WHERE id = ? FOR UPDATE")
                .param(id)
                .query(StockService::batch)
                .optional()
                .orElseThrow(() -> StockException.notFound("Batch", id));
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(rules.now(), ZoneOffset.UTC);
    }

    private List<WriteOff> writeOffs(String where, List<?> params) {
        return jdbc.sql("""
                        SELECT w.id, w.batch_id, b.sku, b.lot, b.expires_on, w.units, w.reason,
                               w.written_off_at, w.warehouse_day
                        FROM write_off w JOIN batch b ON b.id = w.batch_id
                        WHERE %s ORDER BY w.warehouse_day, w.id""".formatted(where))
                .params(params)
                .query((rs, n) -> new WriteOff(
                        rs.getLong("id"),
                        rs.getLong("batch_id"),
                        rs.getString("sku"),
                        rs.getString("lot"),
                        rs.getObject("expires_on", LocalDate.class),
                        rs.getInt("units"),
                        WriteOffReason.of(rs.getString("reason")),
                        rs.getObject("written_off_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("warehouse_day", LocalDate.class)))
                .list();
    }

    private static Batch batch(ResultSet rs, int row) throws SQLException {
        return new Batch(
                rs.getLong("id"),
                rs.getString("sku"),
                rs.getString("lot"),
                rs.getObject("expires_on", LocalDate.class),
                rs.getObject("received_at", OffsetDateTime.class).toInstant(),
                rs.getInt("received"),
                rs.getInt("units_left"),
                rs.getString("blocked_reason") == null ? null : BlockReason.of(rs.getString("blocked_reason")));
    }
}
