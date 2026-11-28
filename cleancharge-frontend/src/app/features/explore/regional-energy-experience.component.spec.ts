import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';

import { EnergyApiService } from '../../core/services/energy-api.service';
import { RegionalEnergyForecastBatch } from '../../core/models/energy.model';
import { RegionalEnergyExperienceComponent } from './regional-energy-experience.component';
import { RegionalForecastStore } from './regional-forecast.store';

vi.mock('maplibre-gl', () => ({
  setWorkerUrl: vi.fn(),
  Map: class {
    constructor() {
      throw new Error('WebGL is unavailable in the unit test renderer');
    }
  },
}));

describe('RegionalEnergyExperienceComponent', () => {
  let fixture: ComponentFixture<RegionalEnergyExperienceComponent>;
  let store: RegionalForecastStore;
  const slotMs = 30 * 60 * 1000;
  const firstSlot = Math.ceil(Date.now() / slotMs) * slotMs;
  const iso = (epoch: number) => new Date(epoch).toISOString();

  const batch = (): RegionalEnergyForecastBatch => ({
    source: 'carbon-intensity-api',
    asOf: iso(firstSlot - slotMs),
    from: iso(firstSlot),
    to: iso(firstSlot + slotMs * 2),
    intervalMinutes: 30,
    timeline: [iso(firstSlot), iso(firstSlot + slotMs)],
    regions: [13].map((regionId) => ({
      regionId,
      generation: {
        expectedSlots: 2, validSlots: 2, coveragePercentage: 100, status: 'COMPLETE' as const,
        fetchedAt: iso(firstSlot - slotMs), publishedAt: null, freshness: 'FRESH' as const,
      },
      intensity: {
        expectedSlots: 2, validSlots: 2, coveragePercentage: 100, status: 'COMPLETE' as const,
        fetchedAt: iso(firstSlot - slotMs), publishedAt: null, freshness: 'FRESH' as const,
      },
      slots: [
        { cleanEnergyPercentage: 0, carbonIntensity: { forecast: 0, actual: null, unit: 'gCO2/kWh' as const } },
        { cleanEnergyPercentage: 75, carbonIntensity: { forecast: 110, actual: 105, unit: 'gCO2/kWh' as const } },
      ],
    })),
  });

  const geometryFixture = () => ({
    type: 'FeatureCollection',
    features: Array.from({ length: 14 }, (_, index) => {
      const regionId = index + 1;
      return {
        type: 'Feature',
        id: regionId,
        properties: { regionId, name: `Region ${regionId}`, labelPoint: [-3 + index * 0.1, 54] },
        geometry: { type: 'Polygon', coordinates: [[[-3, 53], [-2.9, 53], [-2.9, 53.1], [-3, 53],]] },
      };
    }),
  });

  beforeEach(async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({ ok: true, json: async () => geometryFixture() })));
    await TestBed.configureTestingModule({
      imports: [RegionalEnergyExperienceComponent],
      providers: [{ provide: EnergyApiService, useValue: { getRegionalForecastBatch: vi.fn(() => of(batch())) } }],
    }).compileComponents();
    store = TestBed.inject(RegionalForecastStore);
    fixture = TestBed.createComponent(RegionalEnergyExperienceComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture.destroy();
    vi.unstubAllGlobals();
  });

  it('keeps the full keyboard and touch region list usable when WebGL is unavailable', async () => {
    await vi.waitFor(() => expect(fixture.nativeElement.textContent).toContain('Interactive map is unavailable'));
    expect(fixture.nativeElement.querySelectorAll('button.region-row')).toHaveLength(14);

    const londonButton = [...fixture.nativeElement.querySelectorAll('button.region-row')]
      .find((button: HTMLButtonElement) => button.textContent.includes('London')) as HTMLButtonElement;
    londonButton.click();
    fixture.detectChanges();
    expect(store.selection.regionId).toBe(13);
    expect(londonButton.getAttribute('aria-pressed')).toBe('true');
  });

  it('keeps metric and time controls local and sends the selected region to the planner action', async () => {
    await vi.waitFor(() => expect(fixture.nativeElement.querySelectorAll('button.region-row')).toHaveLength(14));
    const api = TestBed.inject(EnergyApiService) as unknown as { getRegionalForecastBatch: ReturnType<typeof vi.fn> };
    const rowSeven = [...fixture.nativeElement.querySelectorAll('button.region-row')]
      .find((button: HTMLButtonElement) => button.textContent.includes('West Midlands')) as HTMLButtonElement;
    rowSeven.click();
    fixture.detectChanges();

    const intensityButton = [...fixture.nativeElement.querySelectorAll('.metric-switch button')]
      .find((button: HTMLButtonElement) => button.textContent.includes('Carbon intensity')) as HTMLButtonElement;
    intensityButton.click();
    const slider = fixture.nativeElement.querySelector('#forecast-time') as HTMLInputElement;
    slider.value = '1';
    slider.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const plan = vi.fn();
    fixture.componentInstance.planInRegion.subscribe(plan);
    (fixture.nativeElement.querySelector('.plan-button') as HTMLButtonElement).click();
    expect(store.selection).toEqual({ regionId: 8, metric: 'intensity', slotTimestamp: iso(firstSlot + slotMs) });
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(1);
    expect(plan).toHaveBeenCalledWith(8);
  });
});
