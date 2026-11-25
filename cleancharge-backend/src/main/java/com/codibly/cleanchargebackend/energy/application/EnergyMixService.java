package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.DailyEnergyMixCalculator;
import com.codibly.cleanchargebackend.energy.domain.DailyEnergyMixSummary;
import com.codibly.cleanchargebackend.energy.domain.EnergyDailySnapshot;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataSource;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.config.BusinessTimeConfiguration;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class EnergyMixService {

    private final EnergyDataPort energyData;
    private final Clock clock;

    public EnergyDailySnapshot getDailyMix(Integer regionId) {
        Instant asOf = clock.instant();
        LocalDate today = asOf.atZone(BusinessTimeConfiguration.BUSINESS_ZONE).toLocalDate();
        Instant from = today.atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();
        Instant to = today.plusDays(3).atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();

        List<GenerationSlot> slots;
        if (regionId == null) {
            slots = energyData.getNationalGeneration(from, to);
        } else {
            CiRegion region = CiRegion.findById(regionId)
                    .orElseThrow(() -> new InvalidRequestException("regionId must identify a supported DNO region"));
            if (!region.isDnoRegion()) {
                throw new InvalidRequestException("regionId must identify a supported DNO region");
            }
            slots = energyData.getCiRegionGeneration(regionId, from, to);
        }
        return new EnergyDailySnapshot(
                EnergyDataSource.CARBON_INTENSITY_API,
                asOf,
                regionId,
                DailyEnergyMixCalculator.calculateCurrent(slots, asOf),
                DailyEnergyMixCalculator.calculateDays(slots, today, BusinessTimeConfiguration.BUSINESS_ZONE)
        );
    }

    public List<DailyEnergyMixSummary> getThreeDayMix() {
        return getDailyMix(null).days();
    }
}
