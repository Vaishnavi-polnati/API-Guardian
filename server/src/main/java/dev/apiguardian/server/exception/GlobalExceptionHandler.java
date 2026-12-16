package dev.apiguardian.server.exception;

import dev.apiguardian.server.security.LimitFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.stream.Collectors;
import org.hibernate.JDBCException;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> api(ApiException e, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        if (e.status() == HttpStatus.TOO_MANY_REQUESTS) {
            headers.set(HttpHeaders.RETRY_AFTER, "5");
        } else if (e.status() == HttpStatus.SERVICE_UNAVAILABLE) {
            headers.set(HttpHeaders.RETRY_AFTER, "30");
        }
        return respond(e.status(), headers, e.code(), e.getMessage(), request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Object> conflict(DataIntegrityViolationException e, HttpServletRequest request) {
        // names only: the exception text quotes row values
        String constraint = null;
        String sqlState = null;
        if (e.getCause() instanceof JDBCException jdbc) {
            sqlState = jdbc.getSQLState(); // 23505 duplicate, 22001 too long, 23502 not null ...
            constraint = jdbc instanceof ConstraintViolationException violation ? violation.getConstraintName() : null;
        }
        log.warn("{} {} conflict: {} sqlState {} constraint {}", request.getMethod(), request.getRequestURI(),
                e.getMostSpecificCause().getClass().getSimpleName(), sqlState, constraint);
        return respond(HttpStatus.CONFLICT, new HttpHeaders(), "CONFLICT", "Conflicts with existing data", request);
    }

    @ExceptionHandler(LimitFilter.BodyTooLargeException.class)
    ResponseEntity<Object> tooLarge(LimitFilter.BodyTooLargeException e, HttpServletRequest request) {
        return respond(HttpStatus.PAYLOAD_TOO_LARGE, new HttpHeaders(), "PAYLOAD_TOO_LARGE", e.getMessage(), request);
    }

    // Jackson passes the stream's IOException through, and Spring wraps it
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof UnknownPropertyException unknown) { // names the property, echoes no value
                return respond(HttpStatus.BAD_REQUEST, headers, "VALIDATION_ERROR", unknown.getMessage(),
                        ((ServletWebRequest) request).getRequest());
            }
        }
        if (e.getCause() instanceof LimitFilter.BodyTooLargeException) {
            return handleExceptionInternal(e, null, headers, HttpStatus.PAYLOAD_TOO_LARGE, request);
        }
        return super.handleHttpMessageNotReadable(e, headers, status, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception e, HttpServletRequest request) {
        log.error("{} {} failed", request.getMethod(), request.getRequestURI(), e);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, new HttpHeaders(), "INTERNAL_ERROR",
                "Unexpected server error", request);
    }

    /** Every exception Spring MVC raises itself ends up here. Its text is not echoed: it can quote the input. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        String message = HttpStatus.valueOf(status.value()).getReasonPhrase();
        if (e instanceof MethodArgumentNotValidException invalid) {
            message = invalid.getBindingResult().getFieldErrors().stream()
                    .map(field -> field.getField() + " " + field.getDefaultMessage())
                    .sorted()
                    .collect(Collectors.joining("; "));
        } else if (e instanceof HttpMessageNotReadableException) {
            message = "Request body is not valid JSON or has a value of the wrong type";
        }
        if (status.is5xxServerError()) {
            log.error("Request failed", e);
        }
        return respond(status, headers, ApiError.codeFor(status.value()), message,
                ((ServletWebRequest) request).getRequest());
    }

    // Content type is fixed so that an Accept header cannot turn an error into an empty 406
    private static ResponseEntity<Object> respond(HttpStatusCode status, HttpHeaders headers, String code,
                                                  String message, HttpServletRequest request) {
        return ResponseEntity.status(status)
                .headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(status.value(), code, message, request.getRequestURI()));
    }
}
