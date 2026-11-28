import { RegionalEnergyForecastBatch } from '../../core/models/energy.model';
import { colorForMetricValue } from './map-palette';
import { RegionalForecastValidationError, validateRegionalForecastBatch } from './regional-forecast';

describe('regional forecast validation', () => {
  const makeBatch = (): RegionalEnergyForecastBatch => ({
    source: 'carbon-intensity-api',
    asOf: '2026-11-28T10:00:00Z',
    from: '2026-11-28T10:30:00Z',
    to: '2026-11-28T11:30:00Z',
    intervalMinutes: 30,
    timeline: ['2026-11-28T10:30:00Z', '2026-11-28T11:00:00Z'],
    regions: [1, 13].map((regionId) => ({
      regionId,
      generation: {
        expectedSlots: 2,
        validSlots: 2,
        coveragePercentage: 100,
        status: 'COMPLETE' as const,
        fetchedAt: '2026-11-28T10:00:00Z',
        publishedAt: null,
        freshness: 'FRESH' as const,
      },
      intensity: {
        expectedSlots: 2,
        validSlots: 2,
        coveragePercentage: 100,
        status: 'COMPLETE' as const,
        fetchedAt: '2026-11-28T10:00:00Z',
        publishedAt: null,
        freshness: 'FRESH' as const,
      },
      slots: [
        { cleanEnergyPercentage: 0, carbonIntensity: { forecast: 0, actual: null, unit: 'gCO2/kWh' as const } },
        { cleanEnergyPercentage: 72.5, carbonIntensity: { forecast: 134, actual: 129, unit: 'gCO2/kWh' as const } },
      ],
    })),
  });

  it('keeps aligned UTC half-hours, numeric zero, and forecast separate from actual', () => {
    const result = validateRegionalForecastBatch(makeBatch(), 1234);
    expect(result.epochs).toEqual([Date.parse('2026-11-28T10:30:00Z'), Date.parse('2026-11-28T11:00:00Z')]);
    expect(result.regions.get(13)?.slots[0]).toEqual({
      cleanEnergyPercentage: 0,
      carbonIntensity: { forecast: 0, actual: null, unit: 'gCO2/kWh' },
    });
    expect(result.regions.get(13)?.slots[1].carbonIntensity).toEqual({
      forecast: 134,
      actual: 129,
      unit: 'gCO2/kWh',
    });
    expect(result.receivedAt).toBe(1234);
    expect(result.missingRegionIds).toHaveLength(12);
  });

  it('omits an individual region with a mismatched slot count without shifting any other timeline', () => {
    const batch = makeBatch();
    batch.regions[0].slots.pop();
    const result = validateRegionalForecastBatch(batch);
    expect(result.regions.has(1)).toBe(false);
    expect(result.regions.has(13)).toBe(true);
    expect(result.missingRegionIds).toContain(1);
    expect(result.issues.some((issue) => issue.includes('North Scotland'))).toBe(true);
  });

  it('rejects duplicate DNO IDs and a nonconsecutive timeline', () => {
    const duplicate = makeBatch();
    duplicate.regions.push(duplicate.regions[0]);
    expect(() => validateRegionalForecastBatch(duplicate)).toThrow(RegionalForecastValidationError);

    const brokenAxis = makeBatch();
    brokenAxis.timeline[1] = '2026-11-28T11:30:00Z';
    expect(() => validateRegionalForecastBatch(brokenAxis)).toThrow(/half-hour intervals/);

    const beforeAsOf = makeBatch();
    beforeAsOf.asOf = '2026-11-28T11:00:00Z';
    expect(() => validateRegionalForecastBatch(beforeAsOf)).toThrow(/range does not match/);
  });
});

describe('regional map palette', () => {
  it('uses distinct valid-zero and no-data colours, and rejects out-of-range clean percentages', () => {
    expect(colorForMetricValue('clean', 0)).toBe('#B91C1C');
    expect(colorForMetricValue('clean', 100)).toBe('#2DD4BF');
    expect(colorForMetricValue('intensity', 0)).toBe('#059669');
    expect(colorForMetricValue('intensity', null)).toBe('#64748B');
    expect(colorForMetricValue('clean', 120)).toBe('#64748B');
    expect(colorForMetricValue('intensity', 1000)).toBe('#B91C1C');
  });
});
