package com.codibly.cleanchargebackend.planner.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.planner.domain.ChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindowCalculator;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OptimalChargingWindowService {

    private final EnergyDataPort energyData;
    private final Clock clock;

    public OptimalChargingWindow findOptimalWindow(int hours, RegionScope region) {
        if (hours < 1 || hours > 6) {
            throw new IllegalArgumentException("hours must be between 1 and 6");
        }
        Instant from = clock.instant().truncatedTo(ChronoUnit.HOURS);
        Instant to = from.plus(48, ChronoUnit.HOURS);

        List<GenerationSlot> slots = region == RegionScope.NATIONAL
                ? energyData.getNationalGeneration(from, to)
                : energyData.getRegionalGeneration(region, from, to);

        ChargingWindow window;
        try {
            window = OptimalChargingWindowCalculator.calculate(hours, slots, null);
        } catch (IllegalStateException exception) {
            throw new DependencyUnavailableException("Not enough generation data is currently available", exception);
        }
        return new OptimalChargingWindow(
                region,
                window.start(),
                window.end(),
                window.averageCleanEnergyPercentage()
        );
    }
}
