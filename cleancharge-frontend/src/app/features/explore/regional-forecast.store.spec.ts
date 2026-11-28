import { TestBed } from '@angular/core/testing';
import { Subject, firstValueFrom, of, throwError } from 'rxjs';

import { EnergyApiService } from '../../core/services/energy-api.service';
import { RegionalEnergyForecastBatch } from '../../core/models/energy.model';
import { RegionalForecastStore } from './regional-forecast.store';

describe('RegionalForecastStore', () => {
  let store: RegionalForecastStore;
  let api: { getRegionalForecastBatch: ReturnType<typeof vi.fn> };

  const batch = (): RegionalEnergyForecastBatch => ({
    source: 'carbon-intensity-api',
    asOf: '2026-11-28T10:00:00Z',
    from: '2026-11-28T10:30:00Z',
    to: '2026-11-28T11:30:00Z',
    intervalMinutes: 30,
    timeline: ['2026-11-28T10:30:00Z', '2026-11-28T11:00:00Z'],
    regions: [13].map((regionId) => ({
      regionId,
      generation: {
        expectedSlots: 2, validSlots: 2, coveragePercentage: 100, status: 'COMPLETE' as const,
        fetchedAt: '2026-11-28T10:00:00Z', publishedAt: null, freshness: 'FRESH' as const,
      },
      intensity: {
        expectedSlots: 2, validSlots: 2, coveragePercentage: 100, status: 'COMPLETE' as const,
        fetchedAt: '2026-11-28T10:00:00Z', publishedAt: null, freshness: 'FRESH' as const,
      },
      slots: [
        { cleanEnergyPercentage: 0, carbonIntensity: { forecast: 0, actual: null, unit: 'gCO2/kWh' as const } },
        { cleanEnergyPercentage: 80, carbonIntensity: { forecast: 100, actual: 90, unit: 'gCO2/kWh' as const } },
      ],
    })),
  });

  beforeEach(() => {
    api = { getRegionalForecastBatch: vi.fn(() => of(batch())) };
    TestBed.configureTestingModule({
      providers: [RegionalForecastStore, { provide: EnergyApiService, useValue: api }],
    });
    store = TestBed.inject(RegionalForecastStore);
  });

  it('coalesces concurrent view entry into one regional batch request', async () => {
    const response = new Subject<RegionalEnergyForecastBatch>();
    api.getRegionalForecastBatch.mockReturnValue(response);
    const first = store.load().subscribe();
    const second = store.load().subscribe();
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(1);
    response.next(batch());
    response.complete();
    first.unsubscribe();
    second.unsubscribe();
    expect(store.state.kind).toBe('partial');
    expect(store.data?.regions.get(13)?.slots[0].cleanEnergyPercentage).toBe(0);
  });

  it('reuses a fresh snapshot and keeps map controls local without more energy requests', async () => {
    await firstValueFrom(store.load());
    store.selectMetric('intensity');
    store.selectRegion(7);
    store.selectSlot(1);
    await firstValueFrom(store.load());
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(1);
    expect(store.selection).toEqual({ regionId: 7, metric: 'intensity', slotTimestamp: '2026-11-28T11:00:00Z', cityKey: null });
  });

  it('shares locality selection between views and clears it when the region changes', () => {
    store.selectCity(6, 'liverpool');
    expect(store.selection).toMatchObject({ regionId: 6, cityKey: 'liverpool' });

    store.selectRegion(5);
    expect(store.selection).toMatchObject({ regionId: 5, cityKey: null });
    expect(api.getRegionalForecastBatch).not.toHaveBeenCalled();
  });

  it('ignores a locality paired with the wrong DNO region', () => {
    store.selectCity(5, 'liverpool');
    expect(store.selection).toMatchObject({ regionId: 13, cityKey: null });
  });

  it('makes one new request for explicit refresh', async () => {
    await firstValueFrom(store.load());
    await firstValueFrom(store.load(true));
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(2);
  });

  it('retains the last successful batch after a failed explicit refresh without issuing another request', async () => {
    await firstValueFrom(store.load());
    const cached = store.data;
    api.getRegionalForecastBatch.mockReturnValueOnce(throwError(() => new Error('provider unavailable')));

    const failedRefresh = await firstValueFrom(store.load(true));
    expect(failedRefresh).toMatchObject({ kind: 'error', data: cached });
    await firstValueFrom(store.load());

    expect(store.data).toBe(cached);
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(2);
  });
});
