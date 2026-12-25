package dev.shelflife.web;

import dev.shelflife.stock.Batch;
import dev.shelflife.stock.BatchStatus;
import dev.shelflife.stock.Pick;
import dev.shelflife.stock.Stock;
import dev.shelflife.stock.StockService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** JSON API: receive batches, look at stock, pick. */
@RestController
@RequestMapping("/api")
class StockController {

    static final String SKU = "[A-Za-z0-9][A-Za-z0-9-]{0,39}";
    static final String LOT = "[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}";
    static final int MAX_UNITS = 1_000_000;

    private final StockService stock;

    StockController(StockService stock) {
        this.stock = stock;
    }

    record ReceiveRequest(
            @NotBlank @Pattern(regexp = SKU, message = "use 1 to 40 letters, digits or dashes") String sku,
            @NotBlank @Pattern(regexp = LOT, message = "use 1 to 40 letters, digits, spaces, dots, dashes or slashes")
                    String lot,
            @NotNull LocalDate expiresOn,
            @NotNull @Positive @Max(MAX_UNITS) Integer units) {}

    record PickRequest(
            @NotBlank @Pattern(regexp = SKU, message = "use 1 to 40 letters, digits or dashes") String sku,
            @NotNull @Positive @Max(MAX_UNITS) Integer units) {}

    record BatchResponse(
            long id,
            String sku,
            String lot,
            LocalDate expiresOn,
            Instant receivedAt,
            int received,
            int left,
            String status,
            long daysLeft) {

        static BatchResponse of(Batch b, BatchStatus status, long daysLeft) {
            return new BatchResponse(
                    b.id(), b.sku(), b.lot(), b.expiresOn(), b.receivedAt(), b.received(), b.left(),
                    status.name().toLowerCase(Locale.ROOT), daysLeft);
        }
    }

    record StockResponse(
            String sku, LocalDate today, long pickable, long tooShort, long expired, List<BatchResponse> batches) {}

    record SettingsResponse(String zone, int minDaysLeft, LocalDate today) {}

    @PostMapping("/batches")
    ResponseEntity<BatchResponse> receive(@Valid @RequestBody ReceiveRequest request) {
        Batch batch = stock.receive(request.sku(), request.lot(), request.expiresOn(), request.units());
        return ResponseEntity.created(URI.create("/api/batches/" + batch.id())).body(describe(batch));
    }

    @GetMapping("/batches/{id}")
    BatchResponse batch(@PathVariable long id) {
        return describe(stock.batch(id));
    }

    @GetMapping("/stock/{sku}")
    StockResponse stock(@PathVariable String sku) {
        Stock s = stock.stock(sku);
        return new StockResponse(
                s.sku(),
                s.today(),
                s.units(BatchStatus.PICKABLE),
                s.units(BatchStatus.TOO_SHORT),
                s.units(BatchStatus.EXPIRED),
                s.batches().stream().map(e -> BatchResponse.of(e.batch(), e.status(), e.daysLeft())).toList());
    }

    @PostMapping("/picks")
    ResponseEntity<Pick> pick(@Valid @RequestBody PickRequest request) {
        Pick pick = stock.pick(request.sku(), request.units());
        return ResponseEntity.created(URI.create("/api/picks/" + pick.id())).body(pick);
    }

    @GetMapping("/picks/{id}")
    Pick pickById(@PathVariable long id) {
        return stock.pickById(id);
    }

    @GetMapping("/settings")
    SettingsResponse settings() {
        var rules = stock.rules();
        return new SettingsResponse(rules.zone().getId(), rules.minDaysLeft(), rules.today());
    }

    private BatchResponse describe(Batch batch) {
        LocalDate today = stock.rules().today();
        return BatchResponse.of(batch, stock.rules().status(batch, today), stock.rules().daysLeft(batch, today));
    }
}
