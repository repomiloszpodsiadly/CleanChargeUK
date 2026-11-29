import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject, of } from 'rxjs';

import { EnergyApiService } from '../../core/services/energy-api.service';
import { Charger } from '../../core/models/charging.model';
import { ChargingApiService } from '../../core/services/charging-api.service';
import { RegionalEnergyForecastBatch } from '../../core/models/energy.model';
import { FORECAST_MAXIMUM_AGE_MS, FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';
import { RegionalEnergyExperienceComponent } from './regional-energy-experience.component';
import { RegionalForecastStore } from './regional-forecast.store';

const mapMockState = vi.hoisted(() => ({
  throwOnConstruct: true,
  instances: [] as unknown[],
  popups: [] as { text: string; removed: boolean; added: boolean }[],
  queryFeatureRegionId: null as number | null,
  queryFeatureChargerId: null as string | null,
}));

vi.mock('maplibre-gl', () => {
  class MockMap {
    readonly layers = new Map<string, { id: string; type: string; [key: string]: unknown }>();
    readonly sources = new Map<string, { definition: unknown; setData: ReturnType<typeof vi.fn> }>();
    readonly paintUpdates: { layerId: string; property: string; value: unknown }[] = [];
    readonly featureStates: { source: string; id: string | number; state: Record<string, unknown> }[] = [];
    readonly cameraMoves: { kind: string; value: unknown }[] = [];
    readonly operations: string[] = [];
    readonly handlers = new Map<string, ((event: unknown) => void)[]>();
    readonly canvas = { style: { cursor: '' } };
    readonly controls: unknown[] = [];
    resizeCount = 0;
    removed = false;

    constructor() {
      if (mapMockState.throwOnConstruct) throw new Error('WebGL is unavailable in the unit test renderer');
      mapMockState.instances.push(this);
    }

    addControl(control: unknown): void { this.controls.push(control); }
    on(event: string, handler: (event: never) => void): void {
      const listeners = this.handlers.get(event) ?? [];
      listeners.push(handler as (event: unknown) => void);
      this.handlers.set(event, listeners);
      if (event === 'load') queueMicrotask(() => handler(undefined as never));
    }
    getStyle(): { layers: { id: string; type: string; 'source-layer': string }[] } {
      return { layers: [{ id: 'place_other', type: 'symbol', 'source-layer': 'place' }] };
    }
    addSource(id: string, definition: unknown): void {
      this.sources.set(id, { definition, setData: vi.fn() });
    }
    getSource(id: string): { definition: unknown; setData: ReturnType<typeof vi.fn> } | undefined {
      return this.sources.get(id);
    }
    removeSource(id: string): void { this.sources.delete(id); }
    addLayer(layer: { id: string; type: string; [key: string]: unknown }): void { this.layers.set(layer.id, layer); }
    getLayer(id: string): { id: string; type: string; [key: string]: unknown } | undefined { return this.layers.get(id); }
    removeLayer(id: string): void { this.layers.delete(id); }
    moveLayer(id: string, beforeId?: string): void { this.operations.push(`moveLayer:${id}:${beforeId ?? ''}`); }
    setLayoutProperty(layerId: string, property: string, value: unknown): void {
      const layer = this.layers.get(layerId);
      if (layer) layer['layout'] = { ...(layer['layout'] as object ?? {}), [property]: value };
    }
    setPaintProperty(layerId: string, property: string, value: unknown): void {
      this.paintUpdates.push({ layerId, property, value });
    }
    setFeatureState(target: { source: string; id: string | number }, state: Record<string, unknown>): void {
      this.featureStates.push({ ...target, state });
    }
    getCanvas(): { style: { cursor: string } } { return this.canvas; }
    queryRenderedFeatures(_point?: unknown, options?: { layers?: string[] }): {
      id: number | string; properties: { regionId?: number; chargerId?: string }; layer: { id: string };
    }[] {
      if (options?.layers?.includes('cleancharge-demo-chargers')) {
        const chargerId = mapMockState.queryFeatureChargerId;
        return chargerId === null ? [] : [{
          id: chargerId,
          properties: { chargerId },
          layer: { id: 'cleancharge-demo-chargers' },
        }];
      }
      const regionId = mapMockState.queryFeatureRegionId;
      return regionId === null ? [] : [{
        id: regionId,
        properties: { regionId },
        layer: { id: 'cleancharge-dno-fill' },
      }];
    }
    fitBounds(value: unknown): void { this.operations.push('fitBounds'); this.cameraMoves.push({ kind: 'fitBounds', value }); }
    flyTo(value: unknown): void { this.operations.push('flyTo'); this.cameraMoves.push({ kind: 'flyTo', value }); }
    resize(): void { this.resizeCount++; this.operations.push('resize'); }
    remove(): void { this.removed = true; }
  }

  class MockPopup {
    readonly record: { text: string; removed: boolean; added: boolean };
    constructor() {
      this.record = { text: '', removed: false, added: false };
      mapMockState.popups.push(this.record);
    }
    setLngLat(): this { return this; }
    setText(text: string): this { this.record.text = text; return this; }
    addTo(): this { this.record.added = true; return this; }
    remove(): void { this.record.removed = true; }
  }

  return {
    setWorkerUrl: vi.fn(),
    Map: MockMap,
    NavigationControl: class {},
    AttributionControl: class {},
    Popup: MockPopup,
  };
});

describe('RegionalEnergyExperienceComponent', () => {
  let fixture: ComponentFixture<RegionalEnergyExperienceComponent>;
  let store: RegionalForecastStore;
  let chargerCatalog: Subject<readonly Charger[]>;
  let chargerRetry: Subject<readonly Charger[]>;
  let chargingApi: { getChargers: ReturnType<typeof vi.fn>; retryChargers: ReturnType<typeof vi.fn> };
  let fixtureDestroyed = false;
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
        fetchedAt: iso(Date.now()), publishedAt: null, freshness: 'FRESH' as const,
      },
      intensity: {
        expectedSlots: 2, validSlots: 2, coveragePercentage: 100, status: 'COMPLETE' as const,
        fetchedAt: iso(Date.now()), publishedAt: null, freshness: 'FRESH' as const,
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

  const chargerFixture = (): Charger[] => [
    { id: 'demo-edinburgh-01', name: 'Demo Edinburgh', locality: 'Edinburgh', regionId: 2, latitude: 55.9533, longitude: -3.1883, powerKw: 150, connector: 'CCS2', chargingType: 'DC', source: 'DEMO', active: true },
    { id: 'demo-london-01', name: 'Demo London', locality: 'London', regionId: 13, latitude: 51.5072, longitude: -0.1276, powerKw: 22, connector: 'TYPE_2', chargingType: 'AC', source: 'DEMO', active: true },
    { id: 'demo-liverpool-01', name: 'Demo Liverpool', locality: 'Liverpool', regionId: 6, latitude: 53.4084, longitude: -2.9916, powerKw: 150, connector: 'CCS2', chargingType: 'DC', source: 'DEMO', active: true },
  ];

  beforeEach(async () => {
    mapMockState.throwOnConstruct = true;
    mapMockState.instances.length = 0;
    mapMockState.popups.length = 0;
    mapMockState.queryFeatureRegionId = null;
    mapMockState.queryFeatureChargerId = null;
    chargerCatalog = new Subject<readonly Charger[]>();
    chargerRetry = new Subject<readonly Charger[]>();
    chargingApi = {
      getChargers: vi.fn(() => chargerCatalog.asObservable()),
      retryChargers: vi.fn(() => chargerRetry.asObservable()),
    };
    fixtureDestroyed = false;
    vi.stubGlobal('fetch', vi.fn(async () => ({ ok: true, json: async () => geometryFixture() })));
    await TestBed.configureTestingModule({
      imports: [RegionalEnergyExperienceComponent],
      providers: [
        { provide: EnergyApiService, useValue: { getRegionalForecastBatch: vi.fn(() => of(batch())) } },
        { provide: ChargingApiService, useValue: chargingApi },
        provideRouter([]),
      ],
    }).compileComponents();
    store = TestBed.inject(RegionalForecastStore);
    fixture = TestBed.createComponent(RegionalEnergyExperienceComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    if (!fixtureDestroyed) fixture.destroy();
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  const createInteractiveMap = async () => {
    await vi.waitFor(() => expect(fixture.componentInstance.geometryLoading).toBe(false));
    const mapContainer = fixture.nativeElement.querySelector('.map-canvas') as HTMLDivElement;
    vi.spyOn(mapContainer, 'getBoundingClientRect').mockReturnValue({
      width: 960,
      height: 650,
      top: 0,
      right: 960,
      bottom: 650,
      left: 0,
      x: 0,
      y: 0,
      toJSON: () => ({}),
    } as DOMRect);
    mapMockState.throwOnConstruct = false;
    fixture.componentInstance.retryMap();
    await vi.waitFor(() => expect(mapMockState.instances).toHaveLength(1));
    const map = mapMockState.instances[0] as {
      layers: Map<string, unknown>;
      handlers: Map<string, ((event: unknown) => void)[]>;
      removed: boolean;
    };
    await vi.waitFor(() => expect(map.layers.size).toBeGreaterThanOrEqual(4));
    return map;
  };

  const startControlledClock = (): void => {
    const timers = fixture.componentInstance as unknown as {
      clearAgeTimer(): void;
      clearClockTimer(): void;
    };
    timers.clearAgeTimer();
    timers.clearClockTimer();
    vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] });
    vi.setSystemTime(firstSlot);
  };

  const loadSnapshotWithAges = (generationAgeMs: number, intensityAgeMs: number): void => {
    const response = batch();
    response.regions[0].generation.fetchedAt = iso(firstSlot - generationAgeMs);
    response.regions[0].intensity.fetchedAt = iso(firstSlot - intensityAgeMs);
    const api = TestBed.inject(EnergyApiService) as unknown as { getRegionalForecastBatch: ReturnType<typeof vi.fn> };
    api.getRegionalForecastBatch.mockReturnValueOnce(of(response));
    fixture.componentInstance.refreshForecast();
    fixture.detectChanges();
  };

  const clickRegion = (map: { handlers: Map<string, ((event: unknown) => void)[]> }, regionId: number): void => {
    mapMockState.queryFeatureRegionId = regionId;
    const event = { point: { x: 10, y: 10 }, lngLat: { lng: -0.1276, lat: 51.5072 } };
    map.handlers.get('click')?.forEach((handler) => handler(event));
  };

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

  it('keeps region selection available without WebGL and retries charger locations independently', async () => {
    chargerCatalog.error(new Error('temporary catalogue outage'));
    await vi.waitFor(() => expect(fixture.componentInstance.chargerState).toBe('error'));
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Charger locations could not be loaded.');
    expect(fixture.componentInstance.state.kind).not.toBe('error');
    expect(fixture.nativeElement.querySelector('app-charger-discovery')).toBeNull();

    (fixture.nativeElement.querySelector('.data-notice--error .inline-action') as HTMLButtonElement).click();
    chargerRetry.next(chargerFixture());
    fixture.detectChanges();
    expect(fixture.componentInstance.chargerState).toBe('ready');
    expect(fixture.nativeElement.querySelector('.charger-map-toggle')?.textContent).toContain('Show charger locations');
    expect(fixture.nativeElement.querySelector('.data-notice--error')).toBeNull();
  });

  it('selects the exact map region and preserves the chosen half-hour', async () => {
    const map = await createInteractiveMap();
    const energyApi = TestBed.inject(EnergyApiService) as unknown as { getRegionalForecastBatch: ReturnType<typeof vi.fn> };
    store.selectSlot(1);
    fixture.detectChanges();
    const chosenTime = store.selection.slotTimestamp;

    clickRegion(map, 6);
    fixture.detectChanges();

    expect(store.selection).toMatchObject({ regionId: 6, cityKey: null, slotTimestamp: chosenTime });
    expect(energyApi.getRegionalForecastBatch).toHaveBeenCalledTimes(1);
    expect(fixture.nativeElement.querySelector('#selected-region-title')?.textContent).toContain('North Wales');
  });

  it('keeps the title above map controls and places attribution within the map frame', () => {
    expect(fixture.nativeElement.querySelector('#overview-title')?.textContent).toBe('Charge when the grid is cleaner.');
    const intro = fixture.nativeElement.querySelector('.experience-intro');
    expect(intro?.querySelector('.experience-header')).not.toBeNull();
    expect(intro?.querySelector('.metric-row')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('.experience-subtitle')?.textContent).toContain('next 48 hours');
    expect(fixture.nativeElement.querySelector('.metric-scope')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Generation mix by source');
    expect(fixture.nativeElement.textContent).not.toContain('Forecast carbon intensity');
    expect(fixture.nativeElement.querySelector('.map-attribution')?.closest('.map-frame')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('.map-caption')).toBeNull();
    expect(fixture.nativeElement.querySelector('.time-machine')).toBeNull();
    expect(fixture.nativeElement.querySelector('#forecast-time')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Time machine');
    expect(fixture.nativeElement.querySelector('app-charger-discovery')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Demo charging stations');
  });

  it('keeps the selected-region panel focused on its metric and coverage', async () => {
    await vi.waitFor(() => expect(fixture.componentInstance.data).not.toBeNull());
    fixture.detectChanges();
    const detail = fixture.nativeElement.querySelector('.selected-detail') as HTMLElement;
    expect(detail.querySelectorAll('.secondary-value')).toHaveLength(0);
    expect(detail.textContent).toContain('Generation coverage');
    expect(detail.textContent).not.toContain('Upstream metric snapshot');
    expect(detail.textContent).not.toContain('Upstream metric fetched');
    expect(detail.textContent).not.toContain('Opens the existing forecast planner');

    fixture.componentInstance.selectMetric('intensity');
    fixture.detectChanges();

    expect(detail.querySelector('.metric-name')?.textContent).toContain('Carbon intensity forecast');
    expect(detail.textContent).toContain('Intensity coverage');
    expect(detail.textContent).not.toContain('Upstream metric snapshot');
    expect(detail.textContent).not.toContain('Upstream metric fetched');
    expect(detail.textContent).not.toContain('Opens the existing forecast planner');
  });

  it('installs station markers when the map is ready before the catalogue and uses exact API coordinates', async () => {
    const map = await createInteractiveMap() as unknown as {
      layers: Map<string, { id: string; type: string; layout?: Record<string, unknown> }>;
      sources: Map<string, { definition: { data: { features: { id: string; geometry: { coordinates: number[] } }[] } }; setData: ReturnType<typeof vi.fn> }>;
    };
    expect(map.layers.size).toBe(4);
    chargerCatalog.next(chargerFixture());
    fixture.detectChanges();
    expect(map.layers.has('cleancharge-demo-chargers')).toBe(true);
    expect(map.layers.get('cleancharge-demo-chargers')?.layout?.['visibility']).toBe('none');
    expect(map.sources.get('cleancharge-demo-chargers')?.definition).toMatchObject({ promoteId: 'chargerId' });
    const sourceData = map.sources.get('cleancharge-demo-chargers')!.definition.data;
    expect(sourceData.features).toHaveLength(3);
    expect(sourceData.features.find((feature) => feature.id === 'demo-london-01')?.geometry.coordinates)
      .toEqual([-0.1276, 51.5072]);

    fixture.componentInstance.toggleChargersVisible();
    expect(map.layers.get('cleancharge-demo-chargers')?.layout?.['visibility']).toBe('visible');
    expect(map.sources.get('cleancharge-demo-chargers')?.setData).toHaveBeenCalled();
  });

  it('installs the catalogue before map readiness and gives a marker click priority over a region feature', async () => {
    chargerCatalog.next(chargerFixture());
    fixture.detectChanges();
    const map = await createInteractiveMap() as unknown as {
      layers: Map<string, unknown>;
      handlers: Map<string, ((event: unknown) => void)[]>;
    };
    expect(map.layers.size).toBe(5);
    expect(map.layers.has('cleancharge-demo-chargers')).toBe(true);
    fixture.componentInstance.toggleChargersVisible();
    mapMockState.queryFeatureChargerId = 'demo-london-01';
    mapMockState.queryFeatureRegionId = 6;
    map.handlers.get('click')?.forEach((handler) => handler({ point: { x: 10, y: 10 }, lngLat: { lng: -0.1276, lat: 51.5072 } }));
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedChargerId).toBe('demo-london-01');
    expect(store.selection.regionId).toBe(13);
    expect(mapMockState.popups).toHaveLength(0);
  });

  it('rehydrates one selected marker after map retry and removes the map cleanly on destroy', async () => {
    chargerCatalog.next(chargerFixture());
    fixture.detectChanges();
    const firstMap = await createInteractiveMap() as unknown as { removed: boolean };
    fixture.componentInstance.selectCharger('demo-london-01');
    fixture.componentInstance.retryMap();
    await vi.waitFor(() => expect(mapMockState.instances).toHaveLength(2));
    const secondMap = mapMockState.instances[1] as {
      layers: Map<string, unknown>;
      sources: Map<string, { setData: ReturnType<typeof vi.fn> }>;
      removed: boolean;
    };
    await vi.waitFor(() => expect(secondMap.layers.size).toBe(5));
    expect(firstMap.removed).toBe(true);
    expect(secondMap.sources.get('cleancharge-demo-chargers')?.setData).toHaveBeenCalled();
    expect(fixture.componentInstance.selectedChargerId).toBe('demo-london-01');
    fixture.destroy();
    fixtureDestroyed = true;
    expect(secondMap.removed).toBe(true);
  });

  it('keeps metric selection local and sends the selected region to the planner action', async () => {
    await vi.waitFor(() => expect(fixture.nativeElement.querySelectorAll('button.region-row')).toHaveLength(14));
    const api = TestBed.inject(EnergyApiService) as unknown as { getRegionalForecastBatch: ReturnType<typeof vi.fn> };
    const rowSeven = [...fixture.nativeElement.querySelectorAll('button.region-row')]
      .find((button: HTMLButtonElement) => button.textContent.includes('West Midlands')) as HTMLButtonElement;
    rowSeven.click();
    fixture.detectChanges();

    const intensityButton = [...fixture.nativeElement.querySelectorAll('.metric-switch button')]
      .find((button: HTMLButtonElement) => button.textContent.includes('Carbon intensity')) as HTMLButtonElement;
    intensityButton.click();
    store.selectSlot(1);
    fixture.detectChanges();

    const plan = vi.fn();
    fixture.componentInstance.planInRegion.subscribe(plan);
    (fixture.nativeElement.querySelector('.plan-button') as HTMLButtonElement).click();
    expect(store.selection).toEqual({ regionId: 8, metric: 'intensity', slotTimestamp: iso(firstSlot + slotMs), cityKey: null });
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(1);
    expect(plan).toHaveBeenCalledWith(8);
  });

  it('installs and updates real map layers, searches localities, and resets repeatedly with reduced motion', async () => {
    const map = await createInteractiveMap() as unknown as {
      layers: Map<string, { id: string; type: string; paint?: Record<string, unknown> }>;
      sources: Map<string, { setData: ReturnType<typeof vi.fn> }>;
      cameraMoves: { kind: string; value: unknown }[];
      operations: string[];
      resizeCount: number;
      paintUpdates: { layerId: string; property: string; value: unknown }[];
    };
    expect(map.resizeCount).toBeGreaterThan(0);
    expect(map.operations.indexOf('resize')).toBeLessThan(map.operations.indexOf('fitBounds'));
    expect([...map.layers.keys()]).toEqual(expect.arrayContaining([
      'cleancharge-dno-fill', 'cleancharge-dno-outline', 'cleancharge-dno-labels', 'cleancharge-selected-city',
    ]));
    expect(map.layers.get('cleancharge-dno-fill')?.paint?.['fill-opacity'])
      .toEqual(expect.arrayContaining(['interpolate']));
    expect(map.sources.has('cleancharge-selected-city')).toBe(true);

    fixture.componentInstance.selectMetric('intensity');
    fixture.detectChanges();
    expect(map.paintUpdates.at(-1)).toMatchObject({ layerId: 'cleancharge-dno-fill', property: 'fill-color' });
    expect(fixture.nativeElement.textContent).not.toContain('Forecast carbon intensity');

    const input = fixture.nativeElement.querySelector('#dno-local-search') as HTMLInputElement;
    input.value = 'Hull';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    const cityResult = [...fixture.nativeElement.querySelectorAll('.map-search__results button')]
      .find((button: HTMLButtonElement) => button.textContent?.includes('Kingston upon Hull')) as HTMLButtonElement;
    expect(cityResult).toBeTruthy();
    cityResult.click();
    fixture.detectChanges();
    expect(store.selection).toMatchObject({ regionId: 5, cityKey: 'kingston-upon-hull' });
    expect(map.cameraMoves.at(-1)?.kind).toBe('flyTo');
    expect(map.sources.get('cleancharge-selected-city')?.setData).toHaveBeenCalled();

    fixture.componentInstance.selectRegion(6);
    expect(store.selection).toMatchObject({ regionId: 6, cityKey: null });
    expect(map.cameraMoves.at(-1)?.kind).toBe('fitBounds');
    const fitCount = map.cameraMoves.filter((move) => move.kind === 'fitBounds').length;
    Object.assign(fixture.componentInstance, { reducedMotion: true });
    fixture.componentInstance.resetMapView();
    fixture.componentInstance.resetMapView();
    expect(map.cameraMoves.filter((move) => move.kind === 'fitBounds')).toHaveLength(fitCount + 2);

    const api = TestBed.inject(EnergyApiService) as unknown as { getRegionalForecastBatch: ReturnType<typeof vi.fn> };
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(1);
    expect(fixture.nativeElement.textContent).toContain('North Wales, Merseyside and Cheshire');
  });

  it('dismisses popup when its snapshot ages and keeps expired zero values historical', async () => {
    const map = await createInteractiveMap();
    startControlledClock();
    loadSnapshotWithAges(FORECAST_REFRESH_AFTER_MS - 500, FORECAST_REFRESH_AFTER_MS - 500);
    expect(fixture.componentInstance.currentMetricValue).toBe(0);

    clickRegion(map, 13);
    const freshPopup = mapMockState.popups.at(-1)!;
    expect(freshPopup.added).toBe(true);
    expect(freshPopup.text).toContain('0%');
    expect(freshPopup.removed).toBe(false);

    await vi.advanceTimersByTimeAsync(500);
    fixture.detectChanges();
    expect(freshPopup.removed).toBe(true);
    expect(mapMockState.popups).toHaveLength(1);
    expect(fixture.componentInstance.selectedMetricAgeStatus).toBe('refresh');
    expect(fixture.componentInstance.currentMetricValue).toBe(0);

    const slotBoundary = firstSlot + slotMs + 1;
    await vi.advanceTimersByTimeAsync(slotBoundary - Date.now());
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedSlotHasEnded).toBe(true);

    const expiryBoundary = firstSlot - (FORECAST_REFRESH_AFTER_MS - 500)
      + FORECAST_MAXIMUM_AGE_MS + 1;
    await vi.advanceTimersByTimeAsync(expiryBoundary - Date.now());
    fixture.detectChanges();
    expect(mapMockState.popups).toHaveLength(1);
    expect(fixture.componentInstance.currentMetricValue).toBeNull();
    expect(fixture.componentInstance.expiredMetricValue).toBe(0);
    expect(fixture.nativeElement.querySelector('.selected-detail').textContent)
      .toContain('Expired snapshot historical value 0.0%');
  });

  it('refreshes a stale regional snapshot when a map region is selected', async () => {
    const map = await createInteractiveMap();
    const selectedRegions: number[] = [];
    fixture.componentInstance.regionSelected.subscribe((regionId) => selectedRegions.push(regionId));
    startControlledClock();
    loadSnapshotWithAges(FORECAST_REFRESH_AFTER_MS, FORECAST_REFRESH_AFTER_MS + 1_000);
    expect(fixture.componentInstance.selectedMetricAgeStatus).toBe('refresh');
    expect(fixture.componentInstance.selectedIntensityAgeStatus).toBe('refresh');
    expect(fixture.componentInstance.regionValues.find((region) => region.id === 13)?.display).toContain('Refresh');
    expect(fixture.nativeElement.textContent).not.toContain('At least one regional value needs refreshing');
    expect(fixture.nativeElement.textContent).not.toContain('Refresh recommended; upstream data may be stale.');
    expect(fixture.nativeElement.textContent).not.toContain('Intensity snapshot may be stale; refresh recommended.');

    const api = TestBed.inject(EnergyApiService) as unknown as { getRegionalForecastBatch: ReturnType<typeof vi.fn> };
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(2);
    clickRegion(map, 13);
    fixture.detectChanges();

    expect(selectedRegions).toContain(13);
    expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(3);
    expect(fixture.componentInstance.selectedMetricAgeStatus).toBe('fresh');
    expect(fixture.componentInstance.selectedIntensityAgeStatus).toBe('fresh');
    expect(fixture.componentInstance.regionValues.find((region) => region.id === 13)?.display).not.toContain('Refresh');
    expect(fixture.componentInstance.currentMetricValue).toBe(0);
    expect(mapMockState.popups).toHaveLength(0);
  });

  it('expires the secondary intensity metric independently on visibility restore without fetching', async () => {
    const map = await createInteractiveMap();
    startControlledClock();
    loadSnapshotWithAges(60_000, FORECAST_MAXIMUM_AGE_MS - 500);
    const api = TestBed.inject(EnergyApiService) as unknown as { getRegionalForecastBatch: ReturnType<typeof vi.fn> };
    expect(fixture.componentInstance.metric).toBe('clean');
    expect(fixture.componentInstance.selectedIntensityForecast).toBe(0);
    expect(fixture.componentInstance.selectedIntensityAgeStatus).toBe('refresh');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.secondary-value')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('refresh recommended');

    const visibilityDescriptor = Object.getOwnPropertyDescriptor(document, 'visibilityState');
    try {
      Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
      const activeTimersBeforeHide = vi.getTimerCount();
      document.dispatchEvent(new Event('visibilitychange'));
      expect(vi.getTimerCount()).toBeLessThan(activeTimersBeforeHide);
      await vi.advanceTimersByTimeAsync(501);

      Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
      document.dispatchEvent(new Event('visibilitychange'));
      fixture.detectChanges();
      expect(fixture.componentInstance.selectedMetricAgeStatus).toBe('fresh');
      expect(fixture.componentInstance.selectedIntensityAgeStatus).toBe('expired');
      expect(fixture.componentInstance.selectedIntensityForecast).toBeNull();
      expect(fixture.nativeElement.querySelector('.secondary-value')?.textContent ?? '')
        .not.toContain('gCO2/kWh');
      document.dispatchEvent(new Event('visibilitychange'));
      expect(fixture.componentInstance.selectedIntensityAgeStatus).toBe('expired');
      expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(2);

      const unknownAgeResponse = batch();
      unknownAgeResponse.regions[0].intensity.fetchedAt = null;
      api.getRegionalForecastBatch.mockReturnValueOnce(of(unknownAgeResponse));
      fixture.componentInstance.refreshForecast();
      fixture.detectChanges();
      expect(fixture.componentInstance.selectedIntensityAgeStatus).toBe('unknown');
      expect(fixture.componentInstance.selectedIntensityForecast).toBeNull();
      expect(fixture.nativeElement.querySelector('.secondary-value-status')).toBeNull();
      expect(fixture.nativeElement.textContent).not.toContain('At least one regional value needs refreshing');
      expect(api.getRegionalForecastBatch).toHaveBeenCalledTimes(3);

      clickRegion(map, 13);
      const destroyPopup = mapMockState.popups.at(-1)!;
      const activeTimersBeforeDestroy = vi.getTimerCount();
      fixture.destroy();
      fixtureDestroyed = true;
      expect(destroyPopup.removed).toBe(true);
      expect(map.removed).toBe(true);
      expect(vi.getTimerCount()).toBe(activeTimersBeforeDestroy - 2);
    } finally {
      if (visibilityDescriptor) Object.defineProperty(document, 'visibilityState', visibilityDescriptor);
      else Reflect.deleteProperty(document, 'visibilityState');
    }
  });

  it('dismisses map popups on selection, batch refresh, retry and teardown', async () => {
    const map = await createInteractiveMap();
    clickRegion(map, 13);
    const initialPopup = mapMockState.popups.at(-1)!;
    fixture.componentInstance.selectMetric('intensity');
    expect(initialPopup.removed).toBe(true);

    clickRegion(map, 13);
    const metricPopup = mapMockState.popups.at(-1)!;
    store.selectSlot(1);
    expect(metricPopup.removed).toBe(true);

    clickRegion(map, 13);
    const slotPopup = mapMockState.popups.at(-1)!;
    fixture.componentInstance.selectRegion(12, false);
    expect(slotPopup.removed).toBe(true);

    clickRegion(map, 12);
    const regionPopup = mapMockState.popups.at(-1)!;
    fixture.componentInstance.refreshForecast();
    expect(regionPopup.removed).toBe(true);

    clickRegion(map, 12);
    const refreshPopup = mapMockState.popups.at(-1)!;
    fixture.componentInstance.retryMap();
    expect(refreshPopup.removed).toBe(true);
    expect(map.removed).toBe(true);
  });
});
