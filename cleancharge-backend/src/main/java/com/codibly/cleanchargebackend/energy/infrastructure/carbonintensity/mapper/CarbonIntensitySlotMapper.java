package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper;

import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.OffsetDateTime;

public final class CarbonIntensitySlotMapper {

    private CarbonIntensitySlotMapper() {}

    public static CarbonIntensitySlot toDomain(JsonNode interval) {
        if (interval == null || !interval.isObject()) {
            throw new IllegalArgumentException("Carbon Intensity interval must be an object");
        }
        JsonNode from = interval.get("from");
        JsonNode to = interval.get("to");
        JsonNode intensity = interval.get("intensity");
        if (from == null || !from.isTextual() || to == null || !to.isTextual()) {
            throw new IllegalArgumentException("Carbon Intensity interval timestamps must be strings");
        }
        if (intensity == null || !intensity.isObject()) {
            throw new IllegalArgumentException("Carbon Intensity metric must be an object");
        }

        try {
            return toDomain(from.textValue(), to.textValue(), intensity);
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException("Carbon Intensity interval timestamp is invalid", exception);
        }
    }

    public static CarbonIntensitySlot toDomain(String from, String to, JsonNode intensity) {
        if (from == null || to == null || intensity == null || !intensity.isObject()) {
            throw new IllegalArgumentException("Carbon Intensity interval is incomplete");
        }
        try {
            BigDecimal forecast = tolerantValue(intensity.get("forecast"), "forecast");
            BigDecimal actual = tolerantValue(intensity.get("actual"), "actual");
            return new CarbonIntensitySlot(
                    OffsetDateTime.parse(from).toInstant(),
                    OffsetDateTime.parse(to).toInstant(),
                    forecast,
                    actual
            );
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException("Carbon Intensity interval timestamp is invalid", exception);
        }
    }

    private static BigDecimal value(JsonNode value, String name) {
        if (value == null || value.isNull()) return null;
        if (!value.isNumber()) {
            throw new IllegalArgumentException("Carbon Intensity " + name + " must be numeric or null");
        }
        BigDecimal decimal = value.decimalValue();
        if (decimal.signum() < 0) {
            throw new IllegalArgumentException("Carbon Intensity " + name + " must be nonnegative");
        }
        return decimal;
    }

    /** Keep a usable actual or forecast when its sibling field is malformed. */
    private static BigDecimal tolerantValue(JsonNode value, String name) {
        try {
            return value(value, name);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
