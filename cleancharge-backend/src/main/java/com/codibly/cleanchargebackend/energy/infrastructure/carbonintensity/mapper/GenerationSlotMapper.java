package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationMixDto;

import java.time.OffsetDateTime;
import java.time.Duration;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class GenerationSlotMapper {

    private static final double GENERATION_TOTAL_TOLERANCE_PERCENT = 1.2;

    private GenerationSlotMapper() {}

    public static GenerationSlot toDomain(GenerationIntervalDto dto) {
        Objects.requireNonNull(dto, "Carbon Intensity interval must not be null");
        Objects.requireNonNull(dto.generationmix(), "Carbon Intensity generation mix must not be null");
        if (dto.generationmix().isEmpty()) {
            throw new IllegalArgumentException("Carbon Intensity generation mix must not be empty");
        }
        Objects.requireNonNull(dto.from(), "Carbon Intensity interval start must not be null");
        Objects.requireNonNull(dto.to(), "Carbon Intensity interval end must not be null");
        OffsetDateTime from = OffsetDateTime.parse(dto.from());
        OffsetDateTime to   = OffsetDateTime.parse(dto.to());
        if (!Duration.ofMinutes(30).equals(Duration.between(from.toInstant(), to.toInstant()))
                || !isHalfHourBoundary(from.toInstant()) || !isHalfHourBoundary(to.toInstant())) {
            throw new IllegalArgumentException("Carbon Intensity intervals must be aligned full 30-minute periods");
        }

        Map<FuelType, Double> share = new EnumMap<>(FuelType.class);
        Set<String> sourceFuelNames = new HashSet<>();
        double totalPercentage = 0.0;
        for (GenerationMixDto mix : dto.generationmix()) {
            Objects.requireNonNull(mix, "Carbon Intensity generation mix item must not be null");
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
            FuelType type = FuelType.fromApi(mix.fuel());
            if (!Double.isFinite(mix.perc()) || mix.perc() < 0.0 || mix.perc() > 100.0) {
                throw new IllegalArgumentException("Carbon Intensity fuel percentage must be between 0 and 100");
            }
            totalPercentage += mix.perc();
            if (type == FuelType.OTHER) {
                share.merge(type, mix.perc(), Double::sum);
            } else if (share.putIfAbsent(type, mix.perc()) != null) {
                throw new IllegalArgumentException("Carbon Intensity generation mix contains duplicate fuel categories");
            }
        }
        if (Math.abs(totalPercentage - 100.0) > GENERATION_TOTAL_TOLERANCE_PERCENT) {
            throw new IllegalArgumentException("Carbon Intensity generation mix total is outside the accepted tolerance");
        }

        return new GenerationSlot(from, to, share);
    }

    private static boolean isHalfHourBoundary(java.time.Instant instant) {
        return instant.getNano() == 0 && Math.floorMod(instant.getEpochSecond(), 1800) == 0;
    }

    public static List<GenerationSlot> toDomain(List<GenerationIntervalDto> dtos) {
        return dtos.stream()
                .map(GenerationSlotMapper::toDomain)
                .toList();
    }
}
