package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.infrastructure.resilience.ProviderOperationContext;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.net.URI;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class CarbonIntensityRetryTest {

    private static final Instant FROM = Instant.parse("2018-01-20T12:00:00Z");
    private static final Instant TO = FROM.plusSeconds(1800);
    private static final String PATH = "/generation/2018-01-20T12:00Z/2018-01-20T12:30Z";

    @Test
    void retries503AndHonorsShortRetryAfterBeforeReturningRealData() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "1"));
        server.expect(this::expectGenerationGet)
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));
        List<Duration> waits = new ArrayList<>();

        List<GenerationSlot> result = adapter(restTemplate, waits::add).getNationalGeneration(FROM, TO);

        assertThat(result).hasSize(1);
        assertThat(waits).hasSize(1);
        assertThat(waits.getFirst()).isBetween(Duration.ofSeconds(1), Duration.ofMillis(1100));
        server.verify();
    }

    @Test
    void honorsHttpDateRetryAfterWithoutSleepingInTheTest() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        String retryAt = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.ofInstant(FROM.plusSeconds(2), ZoneOffset.UTC));
        server.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", retryAt));
        server.expect(this::expectGenerationGet)
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));
        List<Duration> waits = new ArrayList<>();

        assertThat(adapter(restTemplate, waits::add).getNationalGeneration(FROM, TO)).hasSize(1);

        assertThat(waits).hasSize(1);
        assertThat(waits.getFirst()).isBetween(Duration.ofSeconds(2), Duration.ofMillis(2100));
        server.verify();
    }

    @Test
    void retriesTransportTimeoutButDoesNotRetrySslFailure() throws IOException {
        RestTemplate timeoutClient = new RestTemplate();
        MockRestServiceServer timeoutServer = MockRestServiceServer.bindTo(timeoutClient).build();
        timeoutServer.expect(this::expectGenerationGet)
                .andRespond(withException(new IOException("timeout", new SocketTimeoutException())));
        timeoutServer.expect(this::expectGenerationGet)
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));
        assertThat(adapter(timeoutClient, delay -> { }).getNationalGeneration(FROM, TO)).hasSize(1);
        timeoutServer.verify();

        RestTemplate sslClient = new RestTemplate();
        MockRestServiceServer sslServer = MockRestServiceServer.bindTo(sslClient).build();
        sslServer.expect(this::expectGenerationGet)
                .andRespond(withException(new SSLHandshakeException("bad certificate")));
        assertThatThrownBy(() -> adapter(sslClient, delay -> { }).getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class);
        sslServer.verify();
    }

    @Test
    void doesNotRetryLongOrInvalidClientFailuresAndRetriesInvalidRetryAfterWithBoundedBackoff() throws IOException {
        RestTemplate longWaitClient = new RestTemplate();
        MockRestServiceServer longWaitServer = MockRestServiceServer.bindTo(longWaitClient).build();
        longWaitServer.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "20"));
        assertThatThrownBy(() -> adapter(longWaitClient, delay -> { }).getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class);
        longWaitServer.verify();

        RestTemplate badRequestClient = new RestTemplate();
        MockRestServiceServer badRequestServer = MockRestServiceServer.bindTo(badRequestClient).build();
        badRequestServer.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> adapter(badRequestClient, delay -> { }).getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class);
        badRequestServer.verify();

        RestTemplate invalidHeaderClient = new RestTemplate();
        MockRestServiceServer invalidHeaderServer = MockRestServiceServer.bindTo(invalidHeaderClient).build();
        invalidHeaderServer.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "later"));
        invalidHeaderServer.expect(this::expectGenerationGet)
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));
        List<Duration> waits = new ArrayList<>();
        assertThat(adapter(invalidHeaderClient, waits::add).getNationalGeneration(FROM, TO)).hasSize(1);
        assertThat(waits).hasSize(1);
        assertThat(waits.getFirst()).isBetween(Duration.ofMillis(100), Duration.ofMillis(200));
        invalidHeaderServer.verify();
    }

    @Test
    void exhaustsAtTwoAttemptsAndDoesNotRetryMalformedJson() {
        RestTemplate exhaustedClient = new RestTemplate();
        MockRestServiceServer exhaustedServer = MockRestServiceServer.bindTo(exhaustedClient).build();
        exhaustedServer.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        exhaustedServer.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT));
        assertThatThrownBy(() -> adapter(exhaustedClient, delay -> { }).getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class);
        exhaustedServer.verify();

        RestTemplate malformedClient = new RestTemplate();
        MockRestServiceServer malformedServer = MockRestServiceServer.bindTo(malformedClient).build();
        malformedServer.expect(this::expectGenerationGet)
                .andRespond(withSuccess("{malformed", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter(malformedClient, delay -> { }).getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class);
        malformedServer.verify();
    }

    @Test
    void honorsSharedOperationDeadlineAcrossNationalMetricRequests() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        AdvancingClock clock = new AdvancingClock(FROM);
        var adapter = new CarbonIntensityEnergyDataAdapter(restTemplate, new ObjectMapper(), properties(),
                clock, delay -> clock.advance(Duration.ofSeconds(9)));
        server.expect(this::expectGenerationGet)
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "1"));

        try (ProviderOperationContext.Scope ignored = ProviderOperationContext.open(FROM.plusSeconds(15))) {
            assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                    .isInstanceOf(DependencyUnavailableException.class);
            assertThatThrownBy(() -> adapter.getNationalCarbonIntensity(FROM, TO))
                    .isInstanceOf(DependencyUnavailableException.class);
        }
        server.verify();
    }

    private void expectGenerationGet(ClientHttpRequest request) {
        assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
        assertThat(request.getURI().getPath()).isEqualTo(PATH);
    }

    private CarbonIntensityEnergyDataAdapter adapter(RestTemplate restTemplate,
                                                       com.codibly.cleanchargebackend.energy.infrastructure.resilience.RetryWaiter waiter) {
        return new CarbonIntensityEnergyDataAdapter(restTemplate, new ObjectMapper(), properties(),
                Clock.fixed(FROM, ZoneOffset.UTC), waiter);
    }

    private static CarbonApiProperties properties() {
        return new CarbonApiProperties(URI.create("http://carbon"), Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    private static String fixture() throws IOException {
        try (var stream = new ClassPathResource("carbon-intensity/national-generation-doc-example.json").getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static final class AdvancingClock extends Clock {
        private final AtomicReference<Instant> now;
        private AdvancingClock(Instant start) { now = new AtomicReference<>(start); }
        private void advance(Duration duration) { now.updateAndGet(value -> value.plus(duration)); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }
}
