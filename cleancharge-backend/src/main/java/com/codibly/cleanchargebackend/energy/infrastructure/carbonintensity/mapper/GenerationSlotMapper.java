package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationMixDto;

import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class GenerationSlotMapper {

    private GenerationSlotMapper() {}

    public static GenerationSlot toDomain(GenerationIntervalDto dto) {
        Objects.requireNonNull(dto, "Carbon Intensity interval must not be null");
        Objects.requireNonNull(dto.generationmix(), "Carbon Intensity generation mix must not be null");
        OffsetDateTime from = OffsetDateTime.parse(dto.from());
        OffsetDateTime to   = OffsetDateTime.parse(dto.to());
        if (!to.isAfter(from)) {
            throw new IllegalArgumentException("Carbon Intensity interval end must be after its start");
        }

        Map<FuelType, Double> share = new EnumMap<>(FuelType.class);
        for (GenerationMixDto mix : dto.generationmix()) {
            Objects.requireNonNull(mix, "Carbon Intensity generation mix item must not be null");
            FuelType type = FuelType.fromApi(mix.fuel());
            if (!Double.isFinite(mix.perc()) || mix.perc() < 0.0 || mix.perc() > 100.0) {
                throw new IllegalArgumentException("Carbon Intensity fuel percentage must be between 0 and 100");
            }
            share.put(type, mix.perc());
        }

        return new GenerationSlot(from, to, share);
    }

    public static List<GenerationSlot> toDomain(List<GenerationIntervalDto> dtos) {
        return dtos.stream()
                .map(GenerationSlotMapper::toDomain)
                .toList();
    }
}
