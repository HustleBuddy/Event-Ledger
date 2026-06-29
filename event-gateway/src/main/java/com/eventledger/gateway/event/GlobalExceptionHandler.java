package com.eventledger.gateway.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ProblemDetail;
import org.slf4j.MDC;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private ResponseEntity<ProblemDetail> createErrorResponse(HttpStatus status, String error, String message, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setTitle(error);
        detail.setProperty("timestamp", Instant.now().toString());
        detail.setProperty("status", status.value());
        detail.setProperty("error", error);
        detail.setProperty("message", message);
        detail.setProperty("path", request.getRequestURI());
        String traceId = MDC.get("traceId");
        detail.setProperty("traceId", traceId != null ? traceId : "");
        return ResponseEntity.status(status).body(detail);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidationExceptions(MethodArgumentNotValidException ex, HttpServletRequest request) {
        log.warn("Validation error: {}", ex.getMessage());
        Map<String, String> errors = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .collect(Collectors.toMap(
                        FieldError::getField,
                        fe -> fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "Invalid value",
                        (error1, error2) -> error1
                ));

        ResponseEntity<ProblemDetail> response = createErrorResponse(HttpStatus.BAD_REQUEST, "Bad Request", "Validation failed", request);
        response.getBody().setProperty("details", errors);
        return response;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleMessageNotReadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        log.warn("Malformed HTTP request: {}", ex.getMessage());
        return createErrorResponse(HttpStatus.BAD_REQUEST, "Bad Request", "Malformed JSON request body or invalid type formats", request);
    }

    @ExceptionHandler(AccountServiceUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleAccountServiceUnavailable(AccountServiceUnavailableException ex, HttpServletRequest request) {
        log.error("Account Service Unavailable: {}", ex.getMessage());
        return createErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable", ex.getMessage(), request);
    }

    @ExceptionHandler(io.github.resilience4j.circuitbreaker.CallNotPermittedException.class)
    public ResponseEntity<ProblemDetail> handleCallNotPermittedException(io.github.resilience4j.circuitbreaker.CallNotPermittedException ex, HttpServletRequest request) {
        log.error("Circuit breaker is open: {}", ex.getMessage());
        return createErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable",
                "Account Service is temporarily unavailable due to repeated failures (Circuit Breaker Open).", request);
    }

    @ExceptionHandler(org.springframework.web.reactive.function.client.WebClientResponseException.class)
    public ResponseEntity<ProblemDetail> handleWebClientResponse(org.springframework.web.reactive.function.client.WebClientResponseException ex, HttpServletRequest request) {
        log.error("Account Service returned error status: {}, body: {}", ex.getStatusCode(), ex.getResponseBodyAsString());
        return createErrorResponse(HttpStatus.valueOf(ex.getStatusCode().value()), "Bad Gateway", "Account Service error: " + ex.getStatusText(), request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleGenericException(Exception ex, HttpServletRequest request) {
        log.error("Uncaught exception occurred", ex);
        return createErrorResponse(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", "An unexpected error occurred: " + ex.getMessage(), request);
    }
}
