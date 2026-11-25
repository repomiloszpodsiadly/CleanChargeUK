package com.codibly.cleanchargebackend.planner.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.planner.domain.ChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindowCalculator;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OptimalChargingWindowService {

    private final EnergyDataPort energyData;
    private final Clock clock;

    private static final Duration SLOT = Duration.ofMinutes(30);

    public OptimalChargingWindow findOptimalWindow(int hours, Integer regionId) {
        validateHours(hours);
        Instant asOf = clock.instant();
        return find(hours, regionId, asOf);
    }

    private OptimalChargingWindow find(int hours, Integer regionId, Instant asOf) {
        CiRegion region = null;
        if (regionId != null) {
            region = CiRegion.findById(regionId)
                    .orElseThrow(() -> new InvalidRequestException("regionId must identify a supported DNO region"));
            if (!region.isDnoRegion()) {
                throw new InvalidRequestException("regionId must identify a supported DNO region");
            }
        }
        Instant from = floorToSlot(asOf);
        Instant horizon = asOf.plus(Duration.ofHours(48));
        Instant to = ceilToSlot(horizon);
        if (!to.isAfter(from)) to = from.plus(SLOT);
        List<GenerationSlot> slots = regionId == null
                ? energyData.getNationalGeneration(from, to)
                : energyData.getCiRegionGeneration(regionId, from, to);
        ChargingWindow window = OptimalChargingWindowCalculator.calculate(hours, slots, asOf);
        String label = regionId == null ? "NATIONAL" : region.getShortName();
        return new OptimalChargingWindow(regionId, label, asOf, hours, window.status(), window.start(),
                window.end(), window.averageCleanEnergyPercentage());
    }

    private static Instant floorToSlot(Instant value) {
        return Instant.ofEpochSecond(Math.floorDiv(value.getEpochSecond(), SLOT.getSeconds()) * SLOT.getSeconds());
    }

    private static Instant ceilToSlot(Instant value) {
        Instant floor = floorToSlot(value);
        return floor.equals(value) ? value : floor.plus(SLOT);
    }

    private static void validateHours(int hours) {
        if (hours < 1 || hours > 6) throw new InvalidRequestException("hours must be between 1 and 6");
    }
}
