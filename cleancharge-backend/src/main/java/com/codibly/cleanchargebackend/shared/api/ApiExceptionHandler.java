package com.codibly.cleanchargebackend.shared.api;

import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import com.codibly.cleanchargebackend.identity.application.IdentityUnavailableException;
import com.codibly.cleanchargebackend.identity.application.SessionRateLimitExceededException;
import com.codibly.cleanchargebackend.identity.infrastructure.web.AmbiguousSessionCookieException;
import com.codibly.cleanchargebackend.identity.application.SessionRequiredException;
import com.codibly.cleanchargebackend.reservation.application.ReservationConflictException;
import com.codibly.cleanchargebackend.reservation.application.ReservationLimitExceededException;
import com.codibly.cleanchargebackend.reservation.application.ReservationNotFoundException;
import com.codibly.cleanchargebackend.reservation.application.ReservationUnavailableException;
import com.codibly.cleanchargebackend.reservation.domain.InvalidReservationRequestException;
import com.codibly.cleanchargebackend.charging.application.ChargerNotFoundException;
import com.codibly.cleanchargebackend.charging.application.ChargingUnavailableException;
import com.codibly.cleanchargebackend.charging.application.InvalidChargerQueryException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.CacheControl;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.TransactionTimedOutException;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private final ApiProblemFactory problemFactory;

    public ApiExceptionHandler(ApiProblemFactory problemFactory) {
        this.problemFactory = problemFactory;
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<ProblemDetail> handleInvalidRequest(Exception exception, HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request", "The request contains invalid or missing values.",
                "INVALID_REQUEST", request);
    }

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<ProblemDetail> handleInvalidDomainRequest(InvalidRequestException exception, HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request", "One or more supplied values are not supported.",
                "INVALID_REQUEST", request);
    }

    @ExceptionHandler(InvalidReservationRequestException.class)
    public ResponseEntity<ProblemDetail> handleInvalidReservation(
            InvalidReservationRequestException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request", "One or more supplied values are not supported.",
                "INVALID_REQUEST", request);
    }

    @ExceptionHandler(InvalidChargerQueryException.class)
    public ResponseEntity<ProblemDetail> handleInvalidChargerQuery(
            InvalidChargerQueryException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request", "One or more supplied values are not supported.",
                "INVALID_REQUEST", request);
    }

    @ExceptionHandler(ChargerNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleChargerNotFound(
            ChargerNotFoundException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.NOT_FOUND, "Resource not found", "The requested resource does not exist.",
                "RESOURCE_NOT_FOUND", request);
    }

    @ExceptionHandler(ChargingUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleChargingUnavailable(
            ChargingUnavailableException exception,
            HttpServletRequest request
    ) {
        String traceId = traceId(request);
        LOGGER.warn("Charging catalogue unavailable traceId={} method={} exceptionType={}",
                traceId, request.getMethod(), exception.getClass().getSimpleName());
        return response(HttpStatus.SERVICE_UNAVAILABLE, "Charging catalogue temporarily unavailable",
                "Charging information is temporarily unavailable. Please try again later.",
                "DEPENDENCY_UNAVAILABLE", request);
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessException.class,
            TransactionTimedOutException.class})
    public ResponseEntity<ProblemDetail> handleTransientDatabaseFailure(
            RuntimeException exception,
            HttpServletRequest request
    ) {
        String traceId = traceId(request);
        LOGGER.warn("Booking database temporarily unavailable traceId={} method={} exceptionType={}",
                traceId, request.getMethod(), exception.getClass().getSimpleName());
        return response(HttpStatus.SERVICE_UNAVAILABLE, "Booking temporarily unavailable",
                "Booking services are temporarily unavailable. Please try again later.",
                "DEPENDENCY_UNAVAILABLE", request);
    }

    @ExceptionHandler(SessionRequiredException.class)
    public ResponseEntity<ProblemDetail> handleSessionRequired(
            SessionRequiredException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.UNAUTHORIZED, "Booking session required",
                "A valid booking session is required.", "SESSION_REQUIRED", request);
    }

    @ExceptionHandler(ReservationNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleReservationNotFound(
            ReservationNotFoundException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.NOT_FOUND, "Resource not found", "The requested resource does not exist.",
                "RESOURCE_NOT_FOUND", request);
    }

    @ExceptionHandler(ReservationConflictException.class)
    public ResponseEntity<ProblemDetail> handleReservationConflict(
            ReservationConflictException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.CONFLICT, "Reservation unavailable",
                "The charger is not available for the requested interval.", "RESERVATION_CONFLICT", request);
    }

    @ExceptionHandler(ReservationLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleReservationLimit(
            ReservationLimitExceededException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.TOO_MANY_REQUESTS, "Reservation limit reached",
                "The active reservation limit has been reached.", "BOOKING_LIMIT_REACHED", request);
    }

    @ExceptionHandler(ReservationUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleReservationUnavailable(
            ReservationUnavailableException exception,
            HttpServletRequest request
    ) {
        String traceId = traceId(request);
        LOGGER.warn("Reservation persistence unavailable traceId={} method={} exceptionType={}",
                traceId, request.getMethod(), exception.getClass().getSimpleName());
        return response(HttpStatus.SERVICE_UNAVAILABLE, "Booking temporarily unavailable",
                "Booking services are temporarily unavailable. Please try again later.",
                "DEPENDENCY_UNAVAILABLE", request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotAllowed(Exception exception, HttpServletRequest request) {
        return response(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed", "The request method is not supported.",
                "METHOD_NOT_ALLOWED", request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleUnsupportedMediaType(Exception exception, HttpServletRequest request) {
        return response(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type", "The request media type is not supported.",
                "UNSUPPORTED_MEDIA_TYPE", request);
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ProblemDetail> handleNotAcceptable(Exception exception, HttpServletRequest request) {
        return response(HttpStatus.NOT_ACCEPTABLE, "Not acceptable", "The requested response media type is not available.",
                "NOT_ACCEPTABLE", request);
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ProblemDetail> handleNotFound(Exception exception, HttpServletRequest request) {
        return response(HttpStatus.NOT_FOUND, "Resource not found", "The requested resource does not exist.",
                "RESOURCE_NOT_FOUND", request);
    }

    @ExceptionHandler(DependencyUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleDependencyUnavailable(
            DependencyUnavailableException exception,
            HttpServletRequest request
    ) {
        String traceId = traceId(request);
        LOGGER.warn("Dependency unavailable traceId={} method={} exceptionType={}",
                traceId, request.getMethod(), exception.getClass().getSimpleName());
        return response(HttpStatus.SERVICE_UNAVAILABLE, "Service temporarily unavailable",
                "Energy data is temporarily unavailable. Please try again later.",
                "DEPENDENCY_UNAVAILABLE", request);
    }

    @ExceptionHandler(IdentityUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleBookingUnavailable(
            IdentityUnavailableException exception,
            HttpServletRequest request
    ) {
        String traceId = traceId(request);
        LOGGER.warn("Booking persistence unavailable traceId={} method={} exceptionType={}",
                traceId, request.getMethod(), exception.getClass().getSimpleName());
        return response(HttpStatus.SERVICE_UNAVAILABLE, "Booking temporarily unavailable",
                "Booking services are temporarily unavailable. Please try again later.",
                "DEPENDENCY_UNAVAILABLE", request);
    }

    @ExceptionHandler(SessionRateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRateLimitExceeded(
            SessionRateLimitExceededException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.TOO_MANY_REQUESTS, "Too many session requests",
                "A booking session cannot be created right now. Please try again shortly.",
                "SESSION_RATE_LIMITED", request);
    }

    @ExceptionHandler(AmbiguousSessionCookieException.class)
    public ResponseEntity<ProblemDetail> handleAmbiguousSessionCookie(
            AmbiguousSessionCookieException exception,
            HttpServletRequest request
    ) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request", "The request contains invalid or missing values.",
                "INVALID_REQUEST", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception exception, HttpServletRequest request) {
        String traceId = traceId(request);
        LOGGER.error("Request failed traceId={} method={} exceptionType={}",
                traceId, request.getMethod(), exception.getClass().getSimpleName());
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error",
                "The request could not be completed.", "INTERNAL_ERROR", request);
    }

    private ResponseEntity<ProblemDetail> response(
            HttpStatus status,
            String title,
            String detail,
            String code,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .cacheControl(CacheControl.noStore())
                .body(problemFactory.create(status, title, detail, code, request));
    }

    private String traceId(HttpServletRequest request) {
        Object value = request.getAttribute(RequestCorrelationFilter.TRACE_ID_ATTRIBUTE);
        return value instanceof String traceId ? traceId : "unavailable";
    }
}
