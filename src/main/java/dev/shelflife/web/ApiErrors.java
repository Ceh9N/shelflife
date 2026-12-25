package dev.shelflife.web;

import dev.shelflife.stock.StockException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every API error is a problem detail with a stable {@code code}: {@code invalid_input} (400),
 * {@code not_found} (404) or a stock code such as {@code not_enough_stock} (409). Invalid
 * input also names the first {@code field} and lists every problem in {@code errors}.
 */
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    @ExceptionHandler(StockException.class)
    ProblemDetail stock(StockException e) {
        HttpStatus status = switch (e.kind()) {
            case INVALID -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty("code", e.code());
        e.details().forEach(problem::setProperty);
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldError> fields = ex.getBindingResult().getFieldErrors().stream()
                .sorted(Comparator.comparing(FieldError::getField))
                .toList();
        FieldError field = fields.isEmpty() ? null : fields.getFirst();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                field == null ? "The request is not valid." : field.getField() + ": " + field.getDefaultMessage());
        problem.setProperty("code", "invalid_input");
        if (field != null) {
            problem.setProperty("field", field.getField());
            // Every problem, so a form can mark all fields at once. One entry per field.
            Map<String, String> errors = new LinkedHashMap<>();
            fields.forEach(f -> errors.putIfAbsent(f.getField(), f.getDefaultMessage()));
            problem.setProperty("errors", errors.entrySet().stream()
                    .map(e -> Map.of("field", e.getKey(), "detail", e.getValue()))
                    .toList());
        }
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    /** Adds a code to the errors Spring MVC creates itself, such as unreadable JSON. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (body == null && ex instanceof ErrorResponse error) {
            body = error.getBody(); // for example a missing request parameter
        }
        if (body instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            problem.setProperty("code", switch (status.value()) {
                case 400 -> "invalid_input";
                case 404 -> "not_found";
                case 405 -> "method_not_allowed";
                case 415 -> "unsupported_media_type";
                default -> "error";
            });
        }
        return super.handleExceptionInternal(ex, body, headers, status, request);
    }
}
