package com.codibly.cleanchargebackend.energy.infrastructure.metrics;

import io.micrometer.core.instrument.Timer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class EnergyApiMetricsConfiguration implements WebMvcConfigurer {

    private static final String TIMER_ATTRIBUTE = EnergyApiMetricsConfiguration.class.getName() + ".timer";
    private final EnergyMetrics metrics;

    public EnergyApiMetricsConfiguration(ObjectProvider<EnergyMetrics> metrics) {
        this.metrics = metrics.getIfAvailable(EnergyMetrics::noop);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                request.setAttribute(TIMER_ATTRIBUTE, metrics.startApiTimer());
                return true;
            }

            @Override
            public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                        Object handler, Exception exception) {
                Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                String outcome = response.getStatus() < 400 ? "success"
                        : response.getStatus() < 500 ? "client_error" : "server_error";
                Object sample = request.getAttribute(TIMER_ATTRIBUTE);
                if (sample instanceof Timer.Sample timer) {
                    metrics.stopApiTimer(timer, route == null ? "other" : route.toString(), outcome);
                }
            }
        }).addPathPatterns("/api/**");
    }
}
