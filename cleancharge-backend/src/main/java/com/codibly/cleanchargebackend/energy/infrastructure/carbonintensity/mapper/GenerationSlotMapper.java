package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlotPolicy;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationMixDto;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class GenerationSlotMapper {

    private GenerationSlotMapper() {}

    public static GenerationSlot toDomain(GenerationIntervalDto dto) {
        if (dto == null) throw new IllegalArgumentException("Carbon Intensity interval must not be null");
        if (dto.generationmix() == null) {
            throw new IllegalArgumentException("Carbon Intensity generation mix must not be null");
        }
        if (dto.generationmix().isEmpty()) {
            throw new IllegalArgumentException("Carbon Intensity generation mix must not be empty");
        }
        OffsetDateTime from = parseTimestamp(dto.from(), "start");
        OffsetDateTime to = parseTimestamp(dto.to(), "end");

        Map<FuelType, Double> share = new EnumMap<>(FuelType.class);
        Set<String> sourceFuelNames = new HashSet<>();
        for (GenerationMixDto mix : dto.generationmix()) {
            if (mix == null) throw new IllegalArgumentException("Carbon Intensity generation mix item must not be null");
            if (mix.fuel() == null || mix.fuel().isBlank()) {
                throw new IllegalArgumentException("Carbon Intensity fuel name must not be blank");
            }
            String sourceFuelName = mix.fuel().trim().toLowerCase(java.util.Locale.ROOT);
            if (!sourceFuelNames.add(sourceFuelName)) {
                throw new IllegalArgumentException("Carbon Intensity generation mix contains a duplicate fuel");
            }
            if (mix.perc() == null) {
                throw new IllegalArgumentException("Carbon Intensity fuel percentage must not be missing");
            }
            GenerationSlotPolicy.validateFuelShare(mix.perc());
            FuelType type = FuelType.fromApi(mix.fuel());
            if (type == FuelType.OTHER) {
                share.merge(type, mix.perc(), Double::sum);
            } else if (share.putIfAbsent(type, mix.perc()) != null) {
                throw new IllegalArgumentException("Carbon Intensity generation mix contains duplicate fuel categories");
            }
        }
        GenerationSlot slot = new GenerationSlot(from, to, share);
        GenerationSlotPolicy.validate(slot);
        return slot;
    }

    private static OffsetDateTime parseTimestamp(String value, String boundary) {
        if (value == null) throw new IllegalArgumentException("Carbon Intensity interval " + boundary + " must not be null");
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Carbon Intensity interval " + boundary + " is not a valid timestamp", exception);
        }
    }
}
