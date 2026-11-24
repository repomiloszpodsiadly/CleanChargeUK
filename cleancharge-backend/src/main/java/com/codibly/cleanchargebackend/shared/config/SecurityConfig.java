package com.codibly.cleanchargebackend.shared.config;

import com.codibly.cleanchargebackend.shared.api.ApiProblemFactory;
import com.codibly.cleanchargebackend.shared.api.RequestCorrelationFilter;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ApiProblemFactory problemFactory,
            ObjectMapper objectMapper
    ) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/energy-mix",
                                "/api/v1/optimal-charging-window",
                                "/api/v1/regions/**",
                                "/api/energy-mix",
                                "/api/optimal-charging-window",
                                "/api/regions/**",
                                "/actuator/health",
                                "/actuator/health/**"
                        ).permitAll()
                        .anyRequest().denyAll()
                )
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> problemFactory.write(
                                HttpStatus.FORBIDDEN,
                                "Access denied",
                                "This operation is not available.",
                                "ACCESS_DENIED",
                                request,
                                response,
                                objectMapper
                        ))
                        .accessDeniedHandler((request, response, exception) -> problemFactory.write(
                                HttpStatus.FORBIDDEN,
                                "Access denied",
                                "This operation is not available.",
                                "ACCESS_DENIED",
                                request,
                                response,
                                objectMapper
                        ))
                )
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .addFilterBefore(new RequestCorrelationFilter(), AnonymousAuthenticationFilter.class);
        // CSRF protection remains enabled for future cookie-authenticated write operations.
        return http.build();
    }
}
