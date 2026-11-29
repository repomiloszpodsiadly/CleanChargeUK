package com.codibly.cleanchargebackend.shared.config;

import com.codibly.cleanchargebackend.identity.application.SessionService;
import com.codibly.cleanchargebackend.identity.infrastructure.web.SessionCookiePolicy;
import com.codibly.cleanchargebackend.identity.infrastructure.web.SessionCookieReader;
import com.codibly.cleanchargebackend.shared.api.ApiProblemFactory;
import com.codibly.cleanchargebackend.shared.api.RequestCorrelationFilter;
import com.codibly.cleanchargebackend.shared.security.AllowedOriginPolicy;
import com.codibly.cleanchargebackend.shared.security.IdentityAuthenticationFilter;
import com.codibly.cleanchargebackend.shared.security.OriginValidationFilter;
import com.codibly.cleanchargebackend.shared.security.SpaCsrfTokenRequestHandler;
import com.codibly.cleanchargebackend.shared.security.SpaCookieCsrfTokenRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.session.SessionManagementFilter;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ApiProblemFactory problemFactory,
            ObjectMapper objectMapper,
            SpaCookieCsrfTokenRepository csrfTokenRepository,
            AllowedOriginPolicy originPolicy,
            SessionService sessionService,
            SessionCookieReader cookieReader
    ) throws Exception {
        AccessDeniedHandler deniedHandler = (request, response, exception) -> {
            boolean csrfFailure = exception instanceof CsrfException;
            problemFactory.write(HttpStatus.FORBIDDEN,
                    csrfFailure ? "Request verification failed" : "Access denied",
                    csrfFailure ? "The request could not be verified." : "This operation is not available.",
                    csrfFailure ? "CSRF_INVALID" : "ACCESS_DENIED",
                    request, response, objectMapper);
        };
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/energy/daily",
                                "/api/v1/energy/forecast",
                                "/api/v1/energy/regions",
                                "/api/v1/energy/regions/forecast",
                                "/api/v1/planner/optimal-window",
                                "/api/v1/session/csrf",
                                "/api/v1/chargers",
                                "/api/v1/chargers/*",
                                "/api/v1/chargers/*/availability",
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/session").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/reservations").authenticated()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/reservations", "/api/v1/reservations/*/cancel").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/reservations/*").authenticated()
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
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                        .withObjectPostProcessor(new ObjectPostProcessor<CsrfFilter>() {
                            @Override
                            public <O extends CsrfFilter> O postProcess(O filter) {
                                filter.setAccessDeniedHandler(deniedHandler);
                                return filter;
                            }
                        }))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .addFilterBefore(new RequestCorrelationFilter(), SecurityContextHolderFilter.class)
                .addFilterBefore(new OriginValidationFilter(originPolicy, problemFactory, objectMapper), CsrfFilter.class)
                // This is cookie-backed API auth, not a servlet login; run after session strategy handling
                // so private reads do not trigger Spring's authentication CSRF-token rotation.
                .addFilterAfter(new IdentityAuthenticationFilter(sessionService, cookieReader,
                        problemFactory, objectMapper), SessionManagementFilter.class);
        return http.build();
    }

    @Bean
    public AllowedOriginPolicy allowedOriginPolicy(Environment environment) {
        return new AllowedOriginPolicy(environment);
    }

    @Bean
    public SessionCookiePolicy sessionCookiePolicy(Environment environment) {
        boolean secureProfile = environment.acceptsProfiles(org.springframework.core.env.Profiles.of("prod"));
        boolean secureProperty = environment.getProperty("cleancharge.identity.session.cookie-secure", Boolean.class, false);
        return new SessionCookiePolicy(secureProfile || secureProperty);
    }

    @Bean
    public SessionCookieReader sessionCookieReader(SessionCookiePolicy cookiePolicy) {
        return new SessionCookieReader(cookiePolicy.sessionCookieName());
    }

    @Bean
    public SpaCookieCsrfTokenRepository csrfTokenRepository(SessionCookiePolicy cookiePolicy) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieName(cookiePolicy.csrfCookieName());
        repository.setHeaderName("X-XSRF-TOKEN");
        repository.setCookiePath("/");
        return new SpaCookieCsrfTokenRepository(repository, cookiePolicy, cookiePolicy.csrfCookieName());
    }

}
