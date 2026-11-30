package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.infrastructure.metrics.EnergyMetrics;
import com.codibly.cleanchargebackend.energy.infrastructure.resilience.ProviderOperationContext;
import com.codibly.cleanchargebackend.energy.infrastructure.resilience.RetryWaiter;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/** Performs bounded requests to the Carbon Intensity provider. */
final class CarbonIntensityProviderClient {

    private static final Logger log = LoggerFactory.getLogger(CarbonIntensityProviderClient.class);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final CarbonApiProperties properties;
    private final Clock clock;
    private final RetryWaiter retryWaiter;
    private final EnergyMetrics metrics;

    CarbonIntensityProviderClient(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            CarbonApiProperties properties,
            Clock clock,
            RetryWaiter retryWaiter,
            EnergyMetrics metrics
    ) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.clock = clock;
        this.retryWaiter = retryWaiter;
        this.metrics = metrics;
        this.baseUrl = properties.baseUrl().toString().replaceAll("/+$", "");
    }

    JsonNode getJson(String path, String endpoint, Object... uriVariables) {
        Instant deadline = ProviderOperationContext.deadlineOr(clock.instant().plusSeconds(15));
        String body = getBodyWithRetry(baseUrl + path, endpoint, deadline, uriVariables);
        if (body == null || body.isBlank()) return null;
        try {
            return objectMapper.readTree(body);
        } catch (JacksonException exception) {
            throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
        }
    }

    private String getBodyWithRetry(String url, String endpoint, Instant deadline, Object... uriVariables) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            Instant now = clock.instant();
            Duration attemptBudget = properties.connectTimeout().plus(properties.readTimeout());
            if (!now.plus(attemptBudget).isBefore(deadline)) {
                throw new DependencyUnavailableException("Carbon Intensity operation deadline exceeded");
            }
            long startedAt = System.nanoTime();
            String outcome = "success";
            try {
                return restTemplate.getForObject(url, String.class, uriVariables);
            } catch (HttpStatusCodeException exception) {
                outcome = "http_error";
                int status = exception.getStatusCode().value();
                if (!isRetryableStatus(status) || attempt == 2 || !waitBeforeRetry(exception, deadline)) {
                    log.warn("Carbon Intensity request failed: status={}, attempts={}", status, attempt);
                    throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
                }
                log.warn("Retrying transient Carbon Intensity response: status={}, attempt={}", status, attempt);
            } catch (ResourceAccessException exception) {
                outcome = "transport_error";
                if (!isTransientTransport(exception) || attempt == 2 || !waitBeforeRetry(null, deadline)) {
                    log.warn("Carbon Intensity transport failed: attempts={}", attempt);
                    throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
                }
                log.warn("Retrying transient Carbon Intensity transport failure: attempt={}", attempt);
            } catch (RestClientException exception) {
                outcome = "client_error";
                throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
            } finally {
                metrics.recordProviderAttempt(endpoint, outcome,
                        Duration.ofNanos(Math.max(0, System.nanoTime() - startedAt)));
            }
        }
        throw new DependencyUnavailableException("Carbon Intensity service is unavailable");
    }

    private boolean waitBeforeRetry(HttpStatusCodeException exception, Instant deadline) {
        Instant now = clock.instant();
        if (!now.isBefore(deadline)) return false;
        Duration remaining = Duration.between(now, deadline);
        Duration delay = retryDelay(exception);
        Duration attemptBudget = properties.connectTimeout().plus(properties.readTimeout());
        if (delay.plus(attemptBudget).compareTo(remaining) >= 0) return false;
        try {
            retryWaiter.await(delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new DependencyUnavailableException("Carbon Intensity request was interrupted", interrupted);
        }
        return clock.instant().plus(attemptBudget).isBefore(deadline);
    }

    private Duration retryDelay(HttpStatusCodeException exception) {
        if (exception != null && exception.getResponseHeaders() != null) {
            String value = exception.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER);
            if (value != null) {
                try {
                    long seconds = Long.parseLong(value.trim());
                    if (seconds >= 0) return Duration.ofSeconds(seconds)
                            .plusMillis(ThreadLocalRandom.current().nextLong(0, 101));
                } catch (NumberFormatException ignored) {
                    try {
                        Instant retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                        Duration until = Duration.between(clock.instant(), retryAt);
                        if (!until.isNegative()) return until
                                .plusMillis(ThreadLocalRandom.current().nextLong(0, 101));
                    } catch (java.time.DateTimeException ignoredDate) {
                        // Invalid Retry-After uses the bounded local backoff below.
                    }
                }
            }
        }
        return Duration.ofMillis(100 + ThreadLocalRandom.current().nextLong(0, 101));
    }

    private boolean isRetryableStatus(int status) {
        return status == 429 || status == 502 || status == 503 || status == 504;
    }

    private boolean isTransientTransport(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SSLException) return false;
            if (cause instanceof SocketTimeoutException || cause instanceof ConnectException
                    || cause instanceof NoRouteToHostException || cause instanceof UnknownHostException
                    || cause instanceof SocketException) return true;
        }
        return false;
    }
}
