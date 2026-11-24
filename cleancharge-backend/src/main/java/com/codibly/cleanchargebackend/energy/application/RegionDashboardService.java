package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.model.RegionChargingWindow;
import com.codibly.cleanchargebackend.energy.application.model.RegionDailyMix;
import com.codibly.cleanchargebackend.energy.application.model.RegionDashboardSummary;
import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.planner.domain.ChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindowCalculator;
import com.codibly.cleanchargebackend.shared.config.BusinessTimeConfiguration;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
public class RegionDashboardService {

    private final EnergyDataPort energyData;
    private final Clock clock;

    public RegionDashboardSummary getRegionSummary(int regionId) {
        CiRegion region = CiRegion.fromId(regionId);
        Instant from = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        Instant to = from.plus(48, java.time.temporal.ChronoUnit.HOURS);
        List<GenerationSlot> slots = energyData.getCiRegionGeneration(region.getId(), from, to);

        if (slots.isEmpty()) {
            throw new DependencyUnavailableException("No generation data is currently available for this region");
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        GenerationSlot current = chooseCurrentSlot(slots, now);
        List<RegionChargingWindow> windows = IntStream.rangeClosed(1, 6)
                .mapToObj(hours -> toRegionWindow(
                        OptimalChargingWindowCalculator.calculate(hours, slots, now)
                ))
                .toList();

        return new RegionDashboardSummary(
                region,
                current.fuelShare(),
                windows,
                computeDailyMixes(slots)
        );
    }

    private GenerationSlot chooseCurrentSlot(List<GenerationSlot> slots, OffsetDateTime now) {
        return slots.stream()
                .filter(slot -> !now.isBefore(slot.from()) && now.isBefore(slot.to()))
                .findFirst()
                .orElse(slots.get(0));
    }

    private RegionChargingWindow toRegionWindow(ChargingWindow window) {
        return new RegionChargingWindow(
                window.hours(),
                window.start(),
                window.end(),
                window.averageCleanEnergyPercentage()
        );
    }

    private List<RegionDailyMix> computeDailyMixes(List<GenerationSlot> slots) {
        Map<LocalDate, List<GenerationSlot>> byDay = new HashMap<>();
        for (GenerationSlot slot : slots) {
            LocalDate day = slot.from().atZoneSameInstant(BusinessTimeConfiguration.BUSINESS_ZONE).toLocalDate();
            byDay.computeIfAbsent(day, ignored -> new ArrayList<>()).add(slot);
        }

        LocalDate today = LocalDate.now(clock);
        List<LocalDate> days = List.of(today, today.plusDays(1), today.plusDays(2));
        List<RegionDailyMix> result = new ArrayList<>();
        for (LocalDate day : days) {
            List<GenerationSlot> daySlots = byDay.getOrDefault(day, List.of());
            Map<FuelType, Double> averages = new EnumMap<>(FuelType.class);
            if (!daySlots.isEmpty()) {
                for (GenerationSlot slot : daySlots) {
                    slot.fuelShare().forEach((fuel, share) -> averages.merge(fuel, share, Double::sum));
                }
                int slotCount = daySlots.size();
                averages.replaceAll((fuel, total) -> total / slotCount);
            }

            double clean = averages.entrySet().stream()
                    .filter(value -> value.getKey().isClean())
                    .mapToDouble(Map.Entry::getValue)
                    .sum();
            result.add(new RegionDailyMix(day, clean, averages));
        }
        return result;
    }
}
