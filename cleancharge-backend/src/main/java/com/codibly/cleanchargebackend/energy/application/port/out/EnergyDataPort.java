package com.codibly.cleanchargebackend.energy.application.port.out;

import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;

import java.time.Instant;
import java.util.List;

public interface EnergyDataPort {

    List<GenerationSlot> getNationalGeneration(Instant from, Instant to);
    List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to);
    List<CarbonIntensitySlot> getNationalCarbonIntensity(Instant from, Instant to);
    List<CarbonIntensitySlot> getCiRegionCarbonIntensity(int ciRegionId, Instant from, Instant to);
    List<RegionalEnergySlot> getRegionalEnergyBatch(Instant from, Instant to);
}
