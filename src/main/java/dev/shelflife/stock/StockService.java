package dev.shelflife.stock;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Keeps batches and picks in memory. One lock guards everything, so two picks can never
 * take the same units. Phase 2 moves this into PostgreSQL.
 */
public class StockService {

    private final ExpiryRules rules;
    private final Map<Long, Batch> batches = new LinkedHashMap<>();
    private final Map<Long, Pick> picks = new LinkedHashMap<>();
    private long lastBatch;
    private long lastPick;

    public StockService(ExpiryRules rules) {
        this.rules = rules;
    }

    public ExpiryRules rules() {
        return rules;
    }

    /** SKUs are compared without regard to case and stored in capitals. */
    public static String normalSku(String sku) {
        return sku.strip().toUpperCase(Locale.ROOT);
    }

    public synchronized Batch receive(String sku, String lot, LocalDate expiresOn, int units) {
        Batch batch = new Batch(++lastBatch, normalSku(sku), lot.strip(), expiresOn, rules.now(), units, units);
        batches.put(batch.id(), batch);
        return batch;
    }

    public synchronized Batch batch(long id) {
        Batch batch = batches.get(id);
        if (batch == null) {
            throw StockException.notFound("Batch", id);
        }
        return batch;
    }

    public synchronized Stock stock(String sku) {
        String wanted = normalSku(sku);
        LocalDate today = rules.today();
        List<Stock.Entry> entries = batches.values().stream()
                .filter(b -> b.sku().equals(wanted) && b.left() > 0)
                .sorted(Fefo.ORDER)
                .map(b -> new Stock.Entry(b, rules.status(b, today), rules.daysLeft(b, today)))
                .toList();
        return new Stock(wanted, today, entries);
    }

    /** Takes units first-expired-first-out, or refuses the whole pick if there are too few. */
    public synchronized Pick pick(String sku, int units) {
        String wanted = normalSku(sku);
        LocalDate today = rules.today();
        List<Batch> own = batches.values().stream().filter(b -> b.sku().equals(wanted)).toList();
        Fefo.Result result = Fefo.allocate(own, units, b -> rules.status(b, today) == BatchStatus.PICKABLE);
        if (result instanceof Fefo.Shortfall(long available)) {
            throw new StockException(
                    StockException.Kind.CONFLICT,
                    "not_enough_stock",
                    "Only " + available + " of " + units + " units of " + wanted + " can be picked today.",
                    Map.of("available", available));
        }
        List<Pick.Line> lines = new ArrayList<>();
        for (Fefo.Allocation a : ((Fefo.Taken) result).allocations()) {
            batches.put(a.batch().id(), a.batch().take(a.units()));
            lines.add(new Pick.Line(a.batch().id(), a.batch().lot(), a.batch().expiresOn(), a.units()));
        }
        Pick pick = new Pick(++lastPick, wanted, units, rules.now(), today, lines);
        picks.put(pick.id(), pick);
        return pick;
    }

    public synchronized Pick pickById(long id) {
        Pick pick = picks.get(id);
        if (pick == null) {
            throw StockException.notFound("Pick", id);
        }
        return pick;
    }
}
