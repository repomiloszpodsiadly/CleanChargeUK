package com.codibly.cleanchargebackend.energy.application.port.out;

import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;

import java.time.Instant;
import java.util.List;

public interface EnergyDataPort {

    List<GenerationSlot> getNationalGeneration(Instant from, Instant to);
    List<GenerationSlot> getRegionalGeneration(RegionScope region, Instant from, Instant to);
    List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to);
}
