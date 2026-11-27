package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.domain.DailyEnergyMixCalculator;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.energy.domain.EnergyDailySnapshot;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataSource;
import com.codibly.cleanchargebackend.shared.config.BusinessTimeConfiguration;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class EnergyMixService {

    private final EnergyForecastService forecasts;
    private final Clock clock;

    public EnergyDailySnapshot getDailyMix(Integer regionId) {
        Instant asOf = clock.instant();
        LocalDate today = asOf.atZone(BusinessTimeConfiguration.BUSINESS_ZONE).toLocalDate();
        EnergyForecastSnapshot snapshot = forecasts.loadThreeLondonDays(regionId, asOf);
        if (snapshot.generationProvenance() == null) {
            throw new DependencyUnavailableException("Carbon Intensity generation data is unavailable");
        }
        List<com.codibly.cleanchargebackend.energy.domain.GenerationSlot> slots = snapshot.generationSlots();
        return new EnergyDailySnapshot(
                EnergyDataSource.CARBON_INTENSITY_API,
                asOf,
                regionId,
                DailyEnergyMixCalculator.calculateCurrent(slots, asOf),
                DailyEnergyMixCalculator.calculateDays(slots, today, BusinessTimeConfiguration.BUSINESS_ZONE),
                snapshot.freshness(), snapshot.generationProvenance(), snapshot.intensityProvenance()
        );
    }
}
