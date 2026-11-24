package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.DailyEnergyMixSummary;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.shared.config.BusinessTimeConfiguration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EnergyMixService {

    private final EnergyDataPort energyData;
    private final Clock clock;

    public List<DailyEnergyMixSummary> getThreeDayMix() {
        LocalDate today = LocalDate.now(clock);
        Instant from = today.atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();
        Instant to = today.plusDays(3).atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();

        List<GenerationSlot> slots = energyData.getNationalGeneration(from, to);
        Map<LocalDate, List<GenerationSlot>> byDay = slots.stream()
                .collect(Collectors.groupingBy(slot ->
                        slot.from().atZoneSameInstant(BusinessTimeConfiguration.BUSINESS_ZONE).toLocalDate()
                ));

        List<DailyEnergyMixSummary> result = new ArrayList<>();
        for (var entry : byDay.entrySet()) {
            Map<FuelType, Double> averages = new EnumMap<>(FuelType.class);
            for (GenerationSlot slot : entry.getValue()) {
                slot.fuelShare().forEach((fuel, share) -> averages.merge(fuel, share, Double::sum));
            }

            int slotCount = entry.getValue().size();
            averages.replaceAll((fuel, total) -> total / slotCount);

            double clean = averages.entrySet().stream()
                    .filter(value -> value.getKey().isClean())
                    .mapToDouble(Map.Entry::getValue)
                    .sum();
            result.add(new DailyEnergyMixSummary(entry.getKey(), RegionScope.NATIONAL, averages, clean));
        }

        return result.stream()
                .sorted(Comparator.comparing(DailyEnergyMixSummary::date))
                .limit(3)
                .toList();
    }
}
