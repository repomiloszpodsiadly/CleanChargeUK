package com.codibly.cleanchargebackend.planner.application;

import com.codibly.cleanchargebackend.energy.application.EnergyForecastService;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.planner.domain.ChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindowCalculator;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class OptimalChargingWindowService {

    private final EnergyForecastService forecasts;
    private final Clock clock;

    public OptimalChargingWindow findOptimalWindow(int hours, Integer regionId) {
        validateHours(hours);
        Instant asOf = clock.instant();
        EnergyForecastSnapshot snapshot = forecasts.loadThreeLondonDays(regionId, asOf);
        if (snapshot.generationProvenance() == null) {
            throw new DependencyUnavailableException("Carbon Intensity generation data is unavailable");
        }
        ChargingWindow window = OptimalChargingWindowCalculator.calculate(hours, snapshot.generationSlots(), asOf);
        String label = regionId == null ? "NATIONAL" : com.codibly.cleanchargebackend.geography.domain.CiRegion.fromId(regionId).getShortName();
        return new OptimalChargingWindow(regionId, label, asOf, hours, window.status(), window.start(),
                window.end(), window.averageCleanEnergyPercentage(), window.coverage(), snapshot.freshness(),
                snapshot.generationProvenance(), snapshot.intensityProvenance());
    }

    private static void validateHours(int hours) {
        if (hours < 1 || hours > 6) throw new InvalidRequestException("hours must be between 1 and 6");
    }
}
