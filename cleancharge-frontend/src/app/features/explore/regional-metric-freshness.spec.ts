import { ForecastMetricMetadata } from '../../core/models/energy.model';
import { FORECAST_MAXIMUM_AGE_MS, FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';
import { assessRegionalMetricAge } from './regional-metric-freshness';

describe('regional metric freshness', () => {
  const now = Date.parse('2026-11-28T12:00:00Z');
  const metadata = (fetchedAt: string | null, freshness: 'FRESH' | 'STALE' | null = 'FRESH'): ForecastMetricMetadata => ({
    expectedSlots: 2,
    validSlots: 2,
    coveragePercentage: 100,
    status: 'COMPLETE',
    fetchedAt,
    publishedAt: null,
    freshness,
  });

  it('recommends refresh at exactly five minutes and expires strictly after sixty minutes', () => {
    expect(assessRegionalMetricAge(metadata(new Date(now - FORECAST_REFRESH_AFTER_MS).toISOString()), now).status)
      .toBe('refresh');
    expect(assessRegionalMetricAge(metadata(new Date(now - FORECAST_MAXIMUM_AGE_MS).toISOString()), now).status)
      .toBe('refresh');
    expect(assessRegionalMetricAge(metadata(new Date(now - FORECAST_MAXIMUM_AGE_MS - 1).toISOString()), now).status)
      .toBe('expired');
  });

  it('uses upstream stale state even when the response was just received', () => {
    expect(assessRegionalMetricAge(metadata(new Date(now - 1_000).toISOString(), 'STALE'), now))
      .toMatchObject({ status: 'refresh', usable: true, ageMs: 1_000 });
  });

  it('does not make old upstream data fresh when a browser receives it now', () => {
    const receivedAt = now;
    const upstreamFetchedAt = new Date(now - 7 * 60_000).toISOString();
    expect(receivedAt).toBe(now);
    expect(assessRegionalMetricAge(metadata(upstreamFetchedAt), now))
      .toMatchObject({ status: 'refresh', usable: true, ageMs: 7 * 60_000 });
  });

  it('treats missing, invalid and future provenance as unavailable for current map colouring', () => {
    expect(assessRegionalMetricAge(metadata(null), now)).toMatchObject({ status: 'unknown', usable: false });
    expect(assessRegionalMetricAge(metadata('not-a-date'), now)).toMatchObject({ status: 'unknown', usable: false });
    expect(assessRegionalMetricAge(metadata(new Date(now + 1).toISOString()), now)).toMatchObject({ status: 'unknown', usable: false });
  });

  it('keeps an explicitly unavailable metric neutral', () => {
    expect(assessRegionalMetricAge({ ...metadata(new Date(now).toISOString()), status: 'UNAVAILABLE' }, now))
      .toMatchObject({ status: 'unavailable', usable: false });
  });

  it('ages clean-generation and carbon-intensity provenance independently', () => {
    const clean = assessRegionalMetricAge(metadata(new Date(now - 4 * 60_000).toISOString()), now);
    const intensity = assessRegionalMetricAge(metadata(new Date(now - 61 * 60_000).toISOString()), now);
    expect(clean).toMatchObject({ status: 'fresh', usable: true });
    expect(intensity).toMatchObject({ status: 'expired', usable: false });
  });
});
