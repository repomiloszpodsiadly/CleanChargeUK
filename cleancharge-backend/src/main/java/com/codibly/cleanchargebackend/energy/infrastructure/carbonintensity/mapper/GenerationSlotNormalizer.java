package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper;

import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class GenerationSlotNormalizer {

    private static final long HALF_HOUR_SECONDS = 30 * 60;

    private GenerationSlotNormalizer() {}

    public static List<GenerationSlot> normalize(List<GenerationSlot> slots, Instant requestedFrom, Instant requestedTo) {
        Objects.requireNonNull(slots, "Carbon Intensity slots must not be null");
        Objects.requireNonNull(requestedFrom, "Requested start must not be null");
        Objects.requireNonNull(requestedTo, "Requested end must not be null");
        if (!requestedTo.isAfter(requestedFrom)
                || !isHalfHourBoundary(requestedFrom)
                || !isHalfHourBoundary(requestedTo)) {
            throw new IllegalArgumentException("Requested Carbon Intensity range must use ordered half-hour boundaries");
        }

        Map<Instant, GenerationSlot> byStart = new TreeMap<>();
        for (GenerationSlot slot : slots) {
            Objects.requireNonNull(slot, "Carbon Intensity slot must not be null");
            Instant originalFrom = slot.from().toInstant();
            Instant originalTo = slot.to().toInstant();
            if (!isHalfHourBoundary(originalFrom) || !isHalfHourBoundary(originalTo)
                    || originalTo.getEpochSecond() - originalFrom.getEpochSecond() != HALF_HOUR_SECONDS) {
                throw new IllegalArgumentException("Carbon Intensity intervals must be aligned full 30-minute periods");
            }
            Instant clippedFrom = originalFrom.isBefore(requestedFrom) ? requestedFrom : originalFrom;
            Instant clippedTo = originalTo.isAfter(requestedTo) ? requestedTo : originalTo;
            if (!clippedTo.isAfter(clippedFrom)) {
                continue;
            }
            if (!isHalfHourBoundary(clippedFrom) || !isHalfHourBoundary(clippedTo)
                    || clippedTo.getEpochSecond() - clippedFrom.getEpochSecond() != HALF_HOUR_SECONDS) {
                throw new IllegalArgumentException("Carbon Intensity range clipping produced an incomplete interval");
            }

            GenerationSlot normalized = new GenerationSlot(
                    OffsetDateTime.ofInstant(clippedFrom, ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(clippedTo, ZoneOffset.UTC),
                    slot.fuelShare()
            );
            GenerationSlot previousAtStart = byStart.putIfAbsent(clippedFrom, normalized);
            if (previousAtStart != null && !previousAtStart.equals(normalized)) {
                throw new IllegalArgumentException("Carbon Intensity returned conflicting intervals");
            }
        }

        List<GenerationSlot> normalized = new ArrayList<>(byStart.values());
        for (int index = 1; index < normalized.size(); index++) {
            GenerationSlot previous = normalized.get(index - 1);
            GenerationSlot current = normalized.get(index);
            if (current.from().toInstant().isBefore(previous.to().toInstant())) {
                throw new IllegalArgumentException("Carbon Intensity returned overlapping intervals");
            }
        }
        return List.copyOf(normalized);
    }

    private static boolean isHalfHourBoundary(Instant instant) {
        return instant.getNano() == 0 && Math.floorMod(instant.getEpochSecond(), HALF_HOUR_SECONDS) == 0;
    }
}
