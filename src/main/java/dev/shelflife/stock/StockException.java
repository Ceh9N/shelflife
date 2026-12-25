package dev.shelflife.stock;

import java.util.Map;

/** A request the stock cannot meet. {@code code} is stable and meant for API clients. */
public class StockException extends RuntimeException {

    public enum Kind { INVALID, NOT_FOUND, CONFLICT }

    private final Kind kind;
    private final String code;
    private final Map<String, Object> details;

    public StockException(Kind kind, String code, String message, Map<String, Object> details) {
        super(message);
        this.kind = kind;
        this.code = code;
        this.details = Map.copyOf(details);
    }

    static StockException notFound(String what, long id) {
        return new StockException(Kind.NOT_FOUND, "not_found", what + " " + id + " does not exist.", Map.of());
    }

    static StockException conflict(String code, String message) {
        return new StockException(Kind.CONFLICT, code, message, Map.of());
    }

    public Kind kind() {
        return kind;
    }

    public String code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }
}
