package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GenerationSlotNormalizerTest {

    private static final Instant FROM = Instant.parse("2025-01-01T10:00:00Z");
    private static final Instant TO = Instant.parse("2025-01-01T11:00:00Z");

    @Test
    void sortsDeduplicatesAndClipsSlotsToTheRequestedRange() {
        GenerationSlot before = slot("2025-01-01T09:30:00Z", "2025-01-01T10:00:00Z", 10.0);
        GenerationSlot first = slot("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z", 20.0);
        GenerationSlot second = slot("2025-01-01T10:30:00Z", "2025-01-01T11:00:00Z", 30.0);
        GenerationSlot after = slot("2025-01-01T11:00:00Z", "2025-01-01T11:30:00Z", 40.0);

        List<GenerationSlot> result = GenerationSlotNormalizer.normalize(
                List.of(after, second, first, before, first), FROM, TO
        );

        assertThat(result).containsExactly(first, second);
    }

    @Test
    void preservesGapsInsteadOfInventingSlots() {
        GenerationSlot first = slot("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z", 20.0);
        GenerationSlot last = slot("2025-01-01T11:00:00Z", "2025-01-01T11:30:00Z", 30.0);

        List<GenerationSlot> result = GenerationSlotNormalizer.normalize(
                List.of(last, first), FROM, Instant.parse("2025-01-01T11:30:00Z")
        );

        assertThat(result).containsExactly(first, last);
    }

    @Test
    void rejectsConflictingDuplicates() {
        GenerationSlot first = slot("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z", 20.0);
        GenerationSlot conflict = slot("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z", 30.0);

        assertThatThrownBy(() -> GenerationSlotNormalizer.normalize(List.of(first, conflict), FROM, TO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("conflicting");
    }

    @Test
    void rejectsMalformedIntervalsAndUnalignedRequestBounds() {
        GenerationSlot tooLong = slot("2025-01-01T10:00:00Z", "2025-01-01T11:00:00Z", 20.0);

        assertThatThrownBy(() -> GenerationSlotNormalizer.normalize(List.of(tooLong), FROM, TO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("30-minute");
        assertThatThrownBy(() -> GenerationSlotNormalizer.normalize(
                List.of(), Instant.parse("2025-01-01T10:15:00Z"), TO
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("half-hour boundaries");
    }

    private static GenerationSlot slot(String from, String to, double cleanPercentage) {
        Map<FuelType, Double> shares = new EnumMap<>(FuelType.class);
        shares.put(FuelType.WIND, cleanPercentage);
        shares.put(FuelType.GAS, 100.0 - cleanPercentage);
        return new GenerationSlot(
                OffsetDateTime.parse(from).withOffsetSameInstant(ZoneOffset.UTC),
                OffsetDateTime.parse(to).withOffsetSameInstant(ZoneOffset.UTC),
                shares
        );
    }
}
