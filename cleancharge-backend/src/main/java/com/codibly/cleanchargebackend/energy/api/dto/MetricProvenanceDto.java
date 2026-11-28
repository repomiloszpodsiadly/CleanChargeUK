package com.codibly.cleanchargebackend.energy.api.dto;

import java.time.Instant;

public record MetricProvenanceDto(Instant fetchedAt, Instant publishedAt) {}
