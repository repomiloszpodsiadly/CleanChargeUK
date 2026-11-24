package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import org.junit.jupiter.api.Test;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.Duration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CarbonIntensityClientConfigurationTest {

    @Test
    void appliesConfiguredConnectionAndResponseTimeouts() {
        RestTemplateBuilder builder = mock(RestTemplateBuilder.class);
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(builder.connectTimeout(any(Duration.class))).thenReturn(builder);
        when(builder.readTimeout(any(Duration.class))).thenReturn(builder);
        when(builder.build()).thenReturn(restTemplate);
        CarbonApiProperties properties = new CarbonApiProperties(
                URI.create("https://api.example"), Duration.ofSeconds(2), Duration.ofSeconds(5)
        );

        new CarbonIntensityClientConfiguration().restTemplate(builder, properties);

        verify(builder).connectTimeout(Duration.ofSeconds(2));
        verify(builder).readTimeout(Duration.ofSeconds(5));
        verify(builder).build();
    }
}
