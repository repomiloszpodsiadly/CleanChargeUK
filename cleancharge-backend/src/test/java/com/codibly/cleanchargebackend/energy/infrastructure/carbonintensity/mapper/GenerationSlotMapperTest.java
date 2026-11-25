package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationMixDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class GenerationSlotMapperTest {

    @Test
    @DisplayName("toDomain: maps from/to and generationmix into GenerationSlot.fuelShare")
    void toDomain_mapsSingleDto() {
        GenerationIntervalDto dto = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                validMix()
        );

        GenerationSlot result = GenerationSlotMapper.toDomain(dto);

        assertThat(result.from()).isEqualTo(OffsetDateTime.parse("2025-01-01T10:00:00Z"));
        assertThat(result.to()).isEqualTo(OffsetDateTime.parse("2025-01-01T10:30:00Z"));

        assertThat(result.fuelShare())
                .hasSize(9)
                .containsEntry(FuelType.fromApi("gas"), 43.6)
                .containsEntry(FuelType.fromApi("wind"), 6.8)
                .containsEntry(FuelType.fromApi("solar"), 18.1);
    }

    @Test
    @DisplayName("toDomain: rejects a fuel repeated in one generation mix")
    void toDomain_rejectsDuplicateFuel() {
        GenerationIntervalDto dto = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                List.of(
                        new GenerationMixDto("gas", 10.0),
                        new GenerationMixDto("gas", 20.0)
                )
        );

        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(dto))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate fuel");
    }

    @Test
    @DisplayName("toDomain(list): maps all intervals preserving order")
    void toDomain_list_mapsAll() {
        GenerationIntervalDto dto1 = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                validMix()
        );
        GenerationIntervalDto dto2 = new GenerationIntervalDto(
                "2025-01-01T10:30:00Z",
                "2025-01-01T11:00:00Z",
                validMix()
        );

        List<GenerationSlot> result = GenerationSlotMapper.toDomain(List.of(dto1, dto2));

        assertThat(result).hasSize(2);
        assertThat(result.get(0).from()).isEqualTo(OffsetDateTime.parse("2025-01-01T10:00:00Z"));
        assertThat(result.get(1).from()).isEqualTo(OffsetDateTime.parse("2025-01-01T10:30:00Z"));
    }

    @Test
    @DisplayName("toDomain: throws when 'from' is invalid ISO-8601 offset date-time")
    void toDomain_throwsWhenFromInvalid() {
        GenerationIntervalDto dto = new GenerationIntervalDto(
                "invalid-date",
                "2025-01-01T10:30:00Z",
                List.of(new GenerationMixDto("gas", 10.0))
        );

        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(dto))
                .isInstanceOf(RuntimeException.class); // DateTimeParseException (runtime)
    }

    @Test
    @DisplayName("toDomain: throws when 'to' is invalid ISO-8601 offset date-time")
    void toDomain_throwsWhenToInvalid() {
        GenerationIntervalDto dto = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "invalid-date",
                List.of(new GenerationMixDto("gas", 10.0))
        );

        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(dto))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("toDomain: maps unknown fuel into OTHER without losing its share")
    void toDomain_mapsUnknownFuelToOther() {
        GenerationIntervalDto dto = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                List.of(
                        new GenerationMixDto("gas", 43.6),
                        new GenerationMixDto("coal", 0.7),
                        new GenerationMixDto("biomass", 4.2),
                        new GenerationMixDto("nuclear", 17.6),
                        new GenerationMixDto("hydro", 1.1),
                        new GenerationMixDto("imports", 6.5),
                        new GenerationMixDto("battery-storage", 0.3),
                        new GenerationMixDto("wind", 6.8),
                        new GenerationMixDto("solar", 18.1)
                )
        );

        GenerationSlot result = GenerationSlotMapper.toDomain(dto);

        assertThat(result.fuelShare())
                .containsEntry(FuelType.OTHER, 0.3)
                .containsEntry(FuelType.WIND, 6.8);
    }

    @Test
    void toDomain_rejectsMissingPercentageAndEmptyMix() {
        GenerationIntervalDto missingPercentage = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                List.of(new GenerationMixDto("gas", null))
        );
        GenerationIntervalDto emptyMix = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                List.of()
        );

        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(missingPercentage))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("missing");
        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(emptyMix))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be empty");
    }

    @Test
    void toDomainPreservesARealZeroShare() {
        GenerationIntervalDto dto = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                List.of(
                        new GenerationMixDto("gas", 50.4),
                        new GenerationMixDto("coal", 0.7),
                        new GenerationMixDto("biomass", 4.2),
                        new GenerationMixDto("nuclear", 17.6),
                        new GenerationMixDto("hydro", 1.1),
                        new GenerationMixDto("imports", 6.5),
                        new GenerationMixDto("other", 0.3),
                        new GenerationMixDto("wind", 0.0),
                        new GenerationMixDto("solar", 18.1)
                )
        );

        GenerationSlot result = GenerationSlotMapper.toDomain(dto);

        assertThat(result.fuelShare()).containsEntry(FuelType.WIND, 0.0);
    }

    @Test
    void toDomain_rejectsInvalidPercentagesAndUnbalancedMix() {
        for (double invalidPercentage : List.of(-0.1, 100.1, Double.NaN, Double.POSITIVE_INFINITY)) {
            GenerationIntervalDto invalid = new GenerationIntervalDto(
                    "2025-01-01T10:00:00Z",
                    "2025-01-01T10:30:00Z",
                    List.of(new GenerationMixDto("gas", invalidPercentage))
            );
            assertThatThrownBy(() -> GenerationSlotMapper.toDomain(invalid))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        GenerationIntervalDto unbalanced = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:30:00Z",
                List.of(new GenerationMixDto("gas", 50.0))
        );
        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(unbalanced))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("total");
    }

    @Test
    void toDomain_rejectsInvalidSlotLengthAndAlignment() {
        GenerationIntervalDto shortSlot = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z",
                "2025-01-01T10:15:00Z",
                validMix()
        );
        GenerationIntervalDto unalignedSlot = new GenerationIntervalDto(
                "2025-01-01T10:01:00Z",
                "2025-01-01T10:31:00Z",
                validMix()
        );

        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(shortSlot))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("30-minute");
        assertThatThrownBy(() -> GenerationSlotMapper.toDomain(unalignedSlot))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("30-minute");
    }

    private static List<GenerationMixDto> validMix() {
        return List.of(
                new GenerationMixDto("gas", 43.6),
                new GenerationMixDto("coal", 0.7),
                new GenerationMixDto("biomass", 4.2),
                new GenerationMixDto("nuclear", 17.6),
                new GenerationMixDto("hydro", 1.1),
                new GenerationMixDto("imports", 6.5),
                new GenerationMixDto("other", 0.3),
                new GenerationMixDto("wind", 6.8),
                new GenerationMixDto("solar", 18.1)
        );
    }
}
