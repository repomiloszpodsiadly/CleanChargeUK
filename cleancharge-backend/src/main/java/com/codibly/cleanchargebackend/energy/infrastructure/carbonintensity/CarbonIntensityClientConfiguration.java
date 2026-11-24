package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

@Configuration
@EnableConfigurationProperties(CarbonApiProperties.class)
public class CarbonIntensityClientConfiguration {

    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder, CarbonApiProperties properties) {
        return builder
                .connectTimeout(properties.connectTimeout())
                .readTimeout(properties.readTimeout())
                .build();
    }
}
