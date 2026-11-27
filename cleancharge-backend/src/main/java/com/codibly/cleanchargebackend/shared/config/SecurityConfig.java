package com.codibly.cleanchargebackend.shared.config;

import com.codibly.cleanchargebackend.shared.api.ApiProblemFactory;
import com.codibly.cleanchargebackend.shared.api.RequestCorrelationFilter;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ApiProblemFactory problemFactory,
            ObjectMapper objectMapper
    ) throws Exception {
        AccessDeniedHandler deniedHandler = (request, response, exception) -> problemFactory.write(
                HttpStatus.FORBIDDEN,
                "Access denied",
                "This operation is not available.",
                "ACCESS_DENIED",
                request,
                response,
                objectMapper
        );
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/energy/daily",
                                "/api/v1/energy/forecast",
                                "/api/v1/energy/regions",
                                "/api/v1/energy/regions/forecast",
                                "/api/v1/planner/optimal-window",
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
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
                        .accessDeniedHandler(deniedHandler)
                )
                .csrf(csrf -> csrf.withObjectPostProcessor(new ObjectPostProcessor<CsrfFilter>() {
                    @Override
                    public <O extends CsrfFilter> O postProcess(O filter) {
                        filter.setAccessDeniedHandler(deniedHandler);
                        return filter;
                    }
                }))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .addFilterBefore(new RequestCorrelationFilter(), SecurityContextHolderFilter.class);
        // CSRF protection remains enabled for future cookie-authenticated write operations.
        return http.build();
    }
}
