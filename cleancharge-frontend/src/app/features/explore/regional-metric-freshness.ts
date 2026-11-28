import { ForecastMetricMetadata } from '../../core/models/energy.model';
import { FORECAST_MAXIMUM_AGE_MS, FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';

export type RegionalMetricFreshness = 'fresh' | 'refresh' | 'expired' | 'unknown' | 'unavailable';

export interface RegionalMetricAge {
  status: RegionalMetricFreshness;
  ageMs: number | null;
  usable: boolean;
}

export function assessRegionalMetricAge(
  metadata: ForecastMetricMetadata | null,
  now: number,
): RegionalMetricAge {
  if (metadata === null || metadata.fetchedAt === null) {
    return { status: 'unknown', ageMs: null, usable: false };
  }
  if (metadata.status === 'UNAVAILABLE') {
    return { status: 'unavailable', ageMs: null, usable: false };
  }

  const fetchedAt = Date.parse(metadata.fetchedAt);
  if (!Number.isFinite(fetchedAt) || fetchedAt > now) {
    return { status: 'unknown', ageMs: null, usable: false };
  }

  const ageMs = now - fetchedAt;
  if (ageMs > FORECAST_MAXIMUM_AGE_MS) {
    return { status: 'expired', ageMs, usable: false };
  }
  if (ageMs >= FORECAST_REFRESH_AFTER_MS || metadata.freshness === 'STALE') {
    return { status: 'refresh', ageMs, usable: true };
  }
  return { status: 'fresh', ageMs, usable: true };
}
