import { CommonModule, DecimalPipe } from '@angular/common';
import {
  AfterViewInit,
  ChangeDetectorRef,
  Component,
  DestroyRef,
  ElementRef,
  EventEmitter,
  Input,
  OnDestroy,
  Output,
  ViewEncapsulation,
  ViewChild,
  inject,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import type { Feature, FeatureCollection, Point } from 'geojson';
import type { Map as MapLibreMap, MapMouseEvent, Popup } from 'maplibre-gl';

import { Charger } from '../../core/models/charging.model';
import { ChargingApiService } from '../../core/services/charging-api.service';
import { ChargerDiscoveryComponent } from './charger-discovery.component';
import { EnergyMapMetric, MAP_PALETTES, NO_DATA_COLOR, colorForMetricValue, mapColorExpression, mapFillOpacityExpression } from './map-palette';
import { DNO_REGIONS, displayNameForRegion } from './dno-region-catalog';
import { DNO_CITIES, DNO_CITY_BY_KEY, DnoCity } from './dno-city-catalog';
import { RegionalForecastState, RegionalForecastStore } from './regional-forecast.store';
import { ValidatedRegionalBatch, ValidatedRegionalForecast } from './regional-forecast';
import { formatLondonInstant, parseLondonInstant } from '../../shared/london-time';
import { FORECAST_MAXIMUM_AGE_MS, FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';
import { assessRegionalMetricAge, RegionalMetricFreshness } from './regional-metric-freshness';

interface GeometryFeature extends Feature {
  id: number;
  properties: {
    regionId: number;
    name: string;
    shortName?: string;
    labelPoint: [number, number];
  };
}

interface GeometryCollection extends FeatureCollection {
  features: GeometryFeature[];
}

interface MapSearchResult {
  key: string;
  kind: 'city' | 'region';
  label: string;
  context: string;
  regionId: number;
  city?: DnoCity;
}

const STYLE_URL = 'https://tiles.openfreemap.org/styles/fiord';
const GEOMETRY_URL = '/maps/dno-regions.geojson';
const MAP_WORKER_URL = '/assets/maplibre-gl-worker.mjs';
const PLAY_INTERVAL_MS = 850;
const FILL_SOURCE_ID = 'cleancharge-dno-regions';
const LABEL_SOURCE_ID = 'cleancharge-dno-labels';
const CITY_SOURCE_ID = 'cleancharge-selected-city';
const FILL_LAYER_ID = 'cleancharge-dno-fill';
const OUTLINE_LAYER_ID = 'cleancharge-dno-outline';
const LABEL_LAYER_ID = 'cleancharge-dno-labels';
const CITY_LAYER_ID = 'cleancharge-selected-city';
const CHARGER_SOURCE_ID = 'cleancharge-demo-chargers';
const CHARGER_LAYER_ID = 'cleancharge-demo-chargers';

@Component({
  selector: 'app-regional-energy-experience',
  standalone: true,
  imports: [CommonModule, DecimalPipe, ChargerDiscoveryComponent],
  encapsulation: ViewEncapsulation.None,
  templateUrl: './regional-energy-experience.component.html',
  styleUrl: './regional-energy-experience.component.css',
})
export class RegionalEnergyExperienceComponent implements AfterViewInit, OnDestroy {
  @Input() expanded = false;
  @Output() planInRegion = new EventEmitter<number>();
  @ViewChild('mapContainer', { static: true }) private mapContainer!: ElementRef<HTMLDivElement>;
  @ViewChild('searchInput') private searchInput?: ElementRef<HTMLInputElement>;

  private readonly store = inject(RegionalForecastStore);
  private readonly chargingApi = inject(ChargingApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly changeDetector = inject(ChangeDetectorRef);
  private map: MapLibreMap | null = null;
  private maplibre: typeof import('maplibre-gl') | null = null;
  private popup: Popup | null = null;
  private geometry: GeometryCollection | null = null;
  private resizeObserver: ResizeObserver | null = null;
  private playTimer: ReturnType<typeof setTimeout> | null = null;
  private clockTimer: ReturnType<typeof setTimeout> | null = null;
  private styleTimeout: ReturnType<typeof setTimeout> | null = null;
  private staleTimeout: ReturnType<typeof setTimeout> | null = null;
  private mapInitialization: Promise<void> | null = null;
  private mapGeneration = 0;
  private motionMediaQuery: MediaQueryList | null = null;
  private destroyed = false;
  private layersInstalled = false;
  private chargerLayerInstalled = false;
  private hasInitialFit = false;
  private styleReady = false;
  private hoveredFeatureId: number | null = null;
  private reducedMotion = false;
  private lastClockObservation: { selectedTime: string | null; slotEnded: boolean } | null = null;

  state: RegionalForecastState = { kind: 'connecting' };
  selectedRegionId = 13;
  metric: EnergyMapMetric = 'clean';
  slotIndex = 0;
  mapError: string | null = null;
  geometryLoading = true;
  geometryError: string | null = null;
  isPlaying = false;
  searchQuery = '';
  selectedCityKey: string | null = null;
  reducedMotionNotice = false;
  now = Date.now();

  chargerState: 'loading' | 'ready' | 'error' = 'loading';
  chargers: readonly Charger[] = [];
  selectedChargerId: string | null = null;
  chargersVisible = false;
  chargerMapError: string | null = null;
  chargerSearchQuery = '';
  chargerRegionFilter = 'all';
  chargerPowerFilter = 'all';
  chargerConnectorFilter = 'all';

  readonly regions = DNO_REGIONS;
  readonly cities = DNO_CITIES;
  readonly palettes = MAP_PALETTES;

  ngAfterViewInit(): void {
    this.chargersVisible = this.expanded;
    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      this.motionMediaQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
      this.reducedMotion = this.motionMediaQuery.matches;
      this.motionMediaQuery.addEventListener('change', this.handleReducedMotionChange);
    }
    this.store.state$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((state) => {
        this.state = state;
        this.dismissPopup();
        this.updateTimeIndex();
        this.refreshSnapshotAge();
        this.refreshLocalClock();
        this.updateMapValues();
        this.changeDetector.markForCheck();
      });
    this.store.selection$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((selection) => {
        this.selectedRegionId = selection.regionId;
        this.metric = selection.metric;
        this.selectedCityKey = selection.cityKey;
        this.clearIncompatibleChargerSelection();
        this.updateTimeIndex();
        this.refreshSnapshotAge();
        this.refreshLocalClock();
        this.dismissPopup();
        this.updateMapValues();
        this.changeDetector.markForCheck();
      });
    this.store.load().pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
    this.loadChargers();
    this.loadGeometry();
    void this.createMap();
    this.observeResize();
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', this.handleVisibilityChange);
      window.addEventListener('pagehide', this.handlePageHide);
    }
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.stopPlayback();
    this.clearClockTimer();
    this.clearAgeTimer();
    if (this.styleTimeout !== null) clearTimeout(this.styleTimeout);
    this.resizeObserver?.disconnect();
    this.motionMediaQuery?.removeEventListener('change', this.handleReducedMotionChange);
    if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', this.handleVisibilityChange);
    if (typeof window !== 'undefined') window.removeEventListener('pagehide', this.handlePageHide);
    this.dismissPopup();
    this.destroyMap();
  }

  get data(): ValidatedRegionalBatch | null {
    return 'data' in this.state ? this.state.data ?? null : null;
  }

  get selectedTime(): string | null {
    return this.data?.timeline[this.slotIndex] ?? null;
  }

  get selectedTimeLabel(): string {
    return formatLondonInstant(this.selectedTime);
  }

  get selectedRegionName(): string {
    return displayNameForRegion(this.selectedRegionId);
  }

  get selectedCity(): DnoCity | null {
    return this.selectedCityKey === null ? null : DNO_CITY_BY_KEY.get(this.selectedCityKey) ?? null;
  }

  get selectedCharger(): Charger | null {
    return this.chargers.find((charger) => charger.id === this.selectedChargerId) ?? null;
  }

  get filteredChargers(): readonly Charger[] {
    const query = normalizeSearchText(this.chargerSearchQuery);
    return this.chargers.filter((charger) => {
      const matchesRegion = this.chargerRegionFilter === 'all'
        || charger.regionId === Number(this.chargerRegionFilter);
      const matchesPower = this.chargerPowerFilter === 'all'
        || charger.powerKw === Number(this.chargerPowerFilter);
      const matchesConnector = this.chargerConnectorFilter === 'all'
        || charger.connector === this.chargerConnectorFilter;
      const matchesSearch = query.length === 0
        || [charger.name, charger.locality].some((value) => normalizeSearchText(value).includes(query));
      return matchesRegion && matchesPower && matchesConnector && matchesSearch;
    });
  }

  get selectedRegionCities(): readonly DnoCity[] {
    return DNO_CITIES.filter((city) => city.regionId === this.selectedRegionId);
  }

  get searchResults(): MapSearchResult[] {
    const query = normalizeSearchText(this.searchQuery);
    if (query.length === 0) return [];
    const cities: MapSearchResult[] = DNO_CITIES
      .filter((city) => [city.name, ...(city.aliases ?? [])].some((term) => normalizeSearchText(term).includes(query)))
      .map((city) => ({
        key: `city:${city.key}`,
        kind: 'city',
        label: city.name,
        context: `DNO ${city.regionId} · ${displayNameForRegion(city.regionId)}`,
        regionId: city.regionId,
        city,
      }));
    const regions: MapSearchResult[] = this.regions
      .filter((region) => [region.name, region.shortName, displayNameForRegion(region.id)]
        .some((term) => normalizeSearchText(term).includes(query)))
      .map((region) => ({
        key: `region:${region.id}`,
        kind: 'region',
        label: displayNameForRegion(region.id),
        context: `DNO region ${region.id}`,
        regionId: region.id,
      }));
    return [...cities, ...regions].slice(0, 12);
  }

  get selectedRegionData(): ValidatedRegionalForecast | null {
    return this.data?.regions.get(this.selectedRegionId) ?? null;
  }

  get selectedSlot() {
    return this.selectedRegionData?.slots[this.slotIndex] ?? null;
  }

  get currentMetricValue(): number | null {
    return this.visibleMetricValue(this.selectedRegionId, this.rawMetricValue(this.selectedSlot));
  }

  get expiredMetricValue(): number | null {
    if (this.metricAge(this.selectedRegionId).status !== 'expired') return null;
    return this.validMetricValue(this.rawMetricValue(this.selectedSlot));
  }

  get selectedMetricAgeStatus(): RegionalMetricFreshness {
    return this.metricAge(this.selectedRegionId).status;
  }

  get selectedMetricAgeLabel(): string {
    const age = this.metricAge(this.selectedRegionId);
    if (age.status === 'unknown') return 'Upstream fetch time unavailable; map values are neutral.';
    if (age.status === 'unavailable') return 'The source marked this metric unavailable.';
    if (age.status === 'expired') return 'Snapshot expired; numeric history is shown separately and the map is neutral.';
    if (age.status === 'refresh') return 'Refresh recommended; upstream data may be stale.';
    return 'Upstream metric snapshot is within its five-minute freshness window.';
  }

  get expiredMetricValueLabel(): string | null {
    const value = this.expiredMetricValue;
    if (value === null) return null;
    return this.metric === 'clean' ? `${value.toFixed(1)}%` : `${value.toFixed(value % 1 === 0 ? 0 : 1)} gCO2/kWh`;
  }

  get currentMetricLabel(): string {
    return this.metric === 'clean' ? 'Clean energy share' : 'Carbon intensity forecast';
  }

  get currentMetricValueLabel(): string {
    const value = this.currentMetricValue;
    if (value === null) {
      if (this.selectedMetricAgeStatus === 'expired') return 'No current data';
      if (this.selectedMetricAgeStatus === 'unknown') return 'Data age unavailable';
      if (this.selectedMetricAgeStatus === 'unavailable') return 'Metric unavailable';
      return 'No data for this half-hour';
    }
    return this.metric === 'clean'
      ? `${value.toFixed(1)}%`
      : `${value.toFixed(value % 1 === 0 ? 0 : 1)} gCO2/kWh`;
  }

  get selectedRegionMetadata() {
    return this.metric === 'clean' ? this.selectedRegionData?.generation ?? null : this.selectedRegionData?.intensity ?? null;
  }

  get selectedIntensityActual(): number | null {
    if (!this.metricAge(this.selectedRegionId, 'intensity').usable) return null;
    return this.validMetricValue(this.selectedSlot?.carbonIntensity?.actual ?? null, 'intensity');
  }

  get selectedIntensityForecast(): number | null {
    if (!this.metricAge(this.selectedRegionId, 'intensity').usable) return null;
    return this.validMetricValue(this.selectedSlot?.carbonIntensity?.forecast ?? null, 'intensity');
  }

  get selectedIntensityAgeStatus(): RegionalMetricFreshness {
    return this.metricAge(this.selectedRegionId, 'intensity').status;
  }

  get selectedIntensityFreshnessNote(): string | null {
    const status = this.selectedIntensityAgeStatus;
    if (status === 'refresh') return 'Intensity snapshot may be stale; refresh recommended.';
    if (status === 'expired') return 'Intensity value hidden because its upstream snapshot has expired.';
    if (status === 'unknown') return 'Intensity value hidden because its upstream fetch time is unknown.';
    if (status === 'unavailable') return 'Intensity is marked unavailable by the source.';
    return null;
  }

  get sourceLabel(): string {
    return this.data?.source ?? 'NESO Carbon Intensity API';
  }

  get legendGradient(): string {
    const stops = MAP_PALETTES[this.metric];
    const last = stops.at(-1)!.value;
    return `linear-gradient(90deg, ${stops.map((stop) => `${stop.color} ${Math.round(stop.value / last * 100)}%`).join(', ')})`;
  }

  get hasData(): boolean {
    return this.data !== null;
  }

  get sliderMaximum(): number {
    return Math.max(0, (this.data?.timeline.length ?? 1) - 1);
  }

  get selectedSlotHasEnded(): boolean {
    const epoch = this.data?.epochs[this.slotIndex];
    return epoch !== undefined && epoch + 30 * 60 * 1000 <= this.now;
  }

  get forecastTimelineHasEnded(): boolean {
    const lastEpoch = this.data?.epochs.at(-1);
    return lastEpoch !== undefined && lastEpoch + 30 * 60 * 1000 <= this.now;
  }

  get isStale(): boolean {
    return this.regions.some((region) => {
      const status = this.metricAge(region.id).status;
      return status === 'refresh' || status === 'expired';
    });
  }

  get regionValues(): {
    id: number; name: string; value: number | null; color: string; display: string; ageStatus: RegionalMetricFreshness;
  }[] {
    return this.regions.map((region) => {
      const row = this.data?.regions.get(region.id);
      const slot = row?.slots[this.slotIndex];
      const rawValue = this.rawMetricValue(slot);
      const ageStatus = this.metricAge(region.id).status;
      const value = this.visibleMetricValue(region.id, rawValue);
      return {
        id: region.id,
        name: displayNameForRegion(region.id),
        value,
        color: colorForMetricValue(this.metric, value),
        display: this.formatRegionValue(value, ageStatus),
        ageStatus,
      };
    });
  }

  selectRegion(regionId: number, navigate = true): void {
    if (!this.regions.some((region) => region.id === regionId)) return;
    this.stopPlayback();
    if (this.selectedCharger && this.selectedCharger.regionId !== regionId) this.selectedChargerId = null;
    const hadSelectedCity = this.selectedCityKey !== null;
    this.store.selectRegion(regionId);
    if (hadSelectedCity) this.updateMapValues();
    this.updateChargerMapSource();
    this.setFeatureStates();
    if (navigate) this.fitMapToRegion(regionId, this.reducedMotion ? 0 : 550);
  }

  selectCity(cityKey: string): void {
    const city = DNO_CITY_BY_KEY.get(cityKey);
    if (city === undefined) return;
    this.stopPlayback();
    this.dismissPopup();
    this.selectedChargerId = null;
    this.store.selectCity(city.regionId, city.key);
    this.moveToCity(city);
    this.updateChargerMapSource();
    this.changeDetector.markForCheck();
  }

  selectSearchResult(result: MapSearchResult): void {
    this.searchQuery = '';
    if (result.kind === 'city' && result.city) this.selectCity(result.city.key);
    else this.selectRegion(result.regionId);
  }

  clearSearch(): void {
    this.searchQuery = '';
    this.searchInput?.nativeElement.focus();
  }

  onSearchInput(event: Event): void {
    this.searchQuery = (event.target as HTMLInputElement).value;
  }

  selectCharger(chargerId: string): void {
    const charger = this.chargers.find((candidate) => candidate.id === chargerId);
    if (!charger) return;
    this.dismissPopup();
    this.selectedChargerId = charger.id;
    this.store.selectRegion(charger.regionId);
    this.moveToCharger(charger);
    this.updateChargerMapSource();
    this.changeDetector.markForCheck();
  }

  toggleChargersVisible(): void {
    this.chargersVisible = !this.chargersVisible;
    this.setChargerLayerVisibility();
  }

  onChargerSearchInput(value: string): void {
    this.chargerSearchQuery = value;
    this.applyChargerFilters();
  }

  onChargerRegionFilter(value: string): void {
    this.chargerRegionFilter = value;
    this.applyChargerFilters();
  }

  onChargerPowerFilter(value: string): void {
    this.chargerPowerFilter = value;
    this.applyChargerFilters();
  }

  onChargerConnectorFilter(value: string): void {
    this.chargerConnectorFilter = value;
    this.applyChargerFilters();
  }

  retryChargers(): void {
    this.chargerState = 'loading';
    this.chargerMapError = null;
    this.changeDetector.markForCheck();
    this.chargingApi.retryChargers().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (chargers) => this.acceptChargers(chargers),
      error: () => this.rejectChargers(),
    });
  }

  selectMetric(metric: EnergyMapMetric): void {
    if (metric === this.metric) return;
    this.stopPlayback();
    this.store.selectMetric(metric);
  }

  selectSlotFromInput(event: Event): void {
    const index = Number((event.target as HTMLInputElement).value);
    this.stopPlayback();
    this.store.selectSlot(index);
  }

  moveSlot(offset: number): void {
    const next = Math.max(0, Math.min(this.sliderMaximum, this.slotIndex + offset));
    this.stopPlayback();
    this.store.selectSlot(next);
  }

  togglePlayback(): void {
    if (this.isPlaying) {
      this.stopPlayback();
      return;
    }
    if (this.reducedMotion) {
      this.reducedMotionNotice = true;
      return;
    }
    if (!this.hasData || this.slotIndex >= this.sliderMaximum) return;
    this.reducedMotionNotice = false;
    this.isPlaying = true;
    this.schedulePlaybackTick();
  }

  refreshForecast(): void {
    this.stopPlayback();
    this.dismissPopup();
    this.store.load(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
  }

  retryMap(): void {
    this.mapError = null;
    this.geometryError = null;
    this.geometryLoading = this.geometry === null;
    if (this.geometry === null) this.loadGeometry();
    this.destroyMap();
    void this.createMap();
  }

  resetMapView(): void {
    this.fitMapToRegions(this.reducedMotion ? 0 : 450);
  }

  requestPlan(): void {
    this.stopPlayback();
    this.planInRegion.emit(this.selectedRegionId);
  }

  formatTime(value: string | null): string {
    return formatLondonInstant(value);
  }

  colorForMetricValue(metric: EnergyMapMetric, value: number | null): string {
    return colorForMetricValue(metric, value);
  }

  metadataFetchedAt(): string {
    return formatLondonInstant(this.selectedRegionMetadata?.fetchedAt ?? null);
  }

  private loadChargers(): void {
    this.chargerState = 'loading';
    this.chargingApi.getChargers().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (chargers) => this.acceptChargers(chargers),
      error: () => this.rejectChargers(),
    });
  }

  private acceptChargers(chargers: readonly Charger[]): void {
    this.chargers = chargers;
    this.chargerState = 'ready';
    this.chargerMapError = null;
    if (!chargers.some((charger) => charger.id === this.selectedChargerId)) this.selectedChargerId = null;
    this.installChargerLayer();
    this.applyChargerFilters();
    this.changeDetector.markForCheck();
  }

  private rejectChargers(): void {
    this.chargerState = 'error';
    this.chargerMapError = 'Demo charger markers could not be loaded. The station list can be retried.';
    this.changeDetector.markForCheck();
  }

  private applyChargerFilters(): void {
    if (this.selectedChargerId !== null
        && !this.filteredChargers.some((charger) => charger.id === this.selectedChargerId)) {
      this.selectedChargerId = null;
    }
    this.updateChargerMapSource();
    this.changeDetector.markForCheck();
  }

  private clearIncompatibleChargerSelection(): void {
    const charger = this.selectedCharger;
    if (charger !== null && (charger.regionId !== this.selectedRegionId || this.selectedCityKey !== null)) {
      this.selectedChargerId = null;
      this.updateChargerMapSource();
    }
  }

  private makeChargerCollection(): FeatureCollection<Point> {
    const features: Feature<Point>[] = this.filteredChargers.map((charger) => ({
      type: 'Feature',
      id: charger.id,
      geometry: { type: 'Point', coordinates: [charger.longitude, charger.latitude] },
      properties: {
        chargerId: charger.id,
        selected: charger.id === this.selectedChargerId,
        name: charger.name,
      },
    }));
    return { type: 'FeatureCollection', features };
  }

  private installChargerLayer(): void {
    const map = this.map;
    if (!map || !this.styleReady || this.chargerState !== 'ready') return;
    try {
      if (!map.getSource(CHARGER_SOURCE_ID)) {
        map.addSource(CHARGER_SOURCE_ID, {
          type: 'geojson',
          data: this.makeChargerCollection(),
          promoteId: 'chargerId',
        });
      }
      if (!map.getLayer(CHARGER_LAYER_ID)) {
        const beforeId = map.getLayer(LABEL_LAYER_ID) ? LABEL_LAYER_ID : this.findLabelInsertionPoint();
        map.addLayer({
          id: CHARGER_LAYER_ID,
          type: 'circle',
          source: CHARGER_SOURCE_ID,
          layout: { visibility: this.chargersVisible ? 'visible' : 'none' },
          paint: {
            'circle-radius': ['interpolate', ['linear'], ['zoom'], 3.5, 4.5, 7, 6.5, 12, 8],
            'circle-color': ['case', ['get', 'selected'], '#10B981', '#2DD4BF'],
            'circle-opacity': 0.96,
            'circle-stroke-color': ['case', ['get', 'selected'], '#FFFFFF', '#08251F'],
            'circle-stroke-width': ['case', ['get', 'selected'], 3, 1.5],
            'circle-stroke-opacity': 0.98,
          },
        }, beforeId);
      }
      this.chargerLayerInstalled = map.getSource(CHARGER_SOURCE_ID) !== undefined
        && map.getLayer(CHARGER_LAYER_ID) !== undefined;
      if (!this.chargerLayerInstalled) throw new Error('Charger marker layer was not installed.');
      if (map.getLayer(LABEL_LAYER_ID)) map.moveLayer(CHARGER_LAYER_ID, LABEL_LAYER_ID);
      this.chargerMapError = null;
      this.updateChargerMapSource();
    } catch {
      this.chargerLayerInstalled = false;
      this.removeChargerArtifacts();
      this.chargerMapError = 'The map could not display charger markers. Use the station list below.';
      this.changeDetector.markForCheck();
    }
  }

  private updateChargerMapSource(): void {
    if (!this.map || !this.styleReady) return;
    if (!this.chargerLayerInstalled) {
      this.installChargerLayer();
      return;
    }
    const source = this.map.getSource(CHARGER_SOURCE_ID) as import('maplibre-gl').GeoJSONSource | undefined;
    source?.setData(this.makeChargerCollection());
    this.setChargerLayerVisibility();
  }

  private setChargerLayerVisibility(): void {
    if (!this.map?.getLayer(CHARGER_LAYER_ID)) return;
    this.map.setLayoutProperty(CHARGER_LAYER_ID, 'visibility', this.chargersVisible ? 'visible' : 'none');
  }

  private removeChargerArtifacts(): void {
    if (!this.map) return;
    try {
      if (this.map.getLayer(CHARGER_LAYER_ID)) this.map.removeLayer(CHARGER_LAYER_ID);
    } catch {
      // Keep cleanup best-effort so a partial style install can be retried.
    }
    try {
      if (this.map.getSource(CHARGER_SOURCE_ID)) this.map.removeSource(CHARGER_SOURCE_ID);
    } catch {
      // Remove the source after attempting to remove the owned layer.
    }
    this.chargerLayerInstalled = false;
  }

  private moveToCharger(charger: Charger): void {
    if (!this.map || !this.styleReady) return;
    this.resizeMapIfReady(this.map);
    this.map.flyTo({
      center: [charger.longitude, charger.latitude],
      zoom: 11.5,
      duration: this.reducedMotion ? 0 : 900,
    });
  }

  private eventChargerId(event: MapMouseEvent): string | null {
    if (!this.map || !this.chargersVisible || !this.chargerLayerInstalled) return null;
    const feature = this.map.queryRenderedFeatures(event.point, { layers: [CHARGER_LAYER_ID] })[0];
    const id = feature?.properties?.['chargerId'] ?? feature?.id;
    return typeof id === 'string' && this.chargers.some((charger) => charger.id === id) ? id : null;
  }

  private readonly handleVisibilityChange = (): void => {
    if (document.visibilityState !== 'visible') {
      this.stopPlayback();
      this.clearClockTimer();
      this.clearAgeTimer();
      this.dismissPopup();
    } else {
      this.refreshLocalClock();
      this.refreshSnapshotAge();
    }
  };

  private readonly handleReducedMotionChange = (event: MediaQueryListEvent): void => {
    this.reducedMotion = event.matches;
    if (this.reducedMotion) this.stopPlayback();
    this.changeDetector.markForCheck();
  };

  private readonly handlePageHide = (): void => this.stopPlayback();

  private createMap(): Promise<void> {
    if (this.destroyed || this.map !== null) return Promise.resolve();
    if (this.mapInitialization !== null) return this.mapInitialization;
    const generation = this.mapGeneration;
    const initialization = this.createMapInstance(generation);
    const tracked = initialization.finally(() => {
      if (this.mapGeneration === generation && this.mapInitialization === tracked) {
        this.mapInitialization = null;
      }
    });
    this.mapInitialization = tracked;
    return tracked;
  }

  private async createMapInstance(generation: number): Promise<void> {
    try {
      const maplibre = await import('maplibre-gl');
      if (this.destroyed || generation !== this.mapGeneration) return;
      this.maplibre = maplibre;
      maplibre.setWorkerUrl(MAP_WORKER_URL);
      const map = new maplibre.Map({
        container: this.mapContainer.nativeElement,
        style: STYLE_URL,
        center: [-3.5, 54.7],
        zoom: 4.4,
        minZoom: 3.5,
        maxZoom: 17.5,
        attributionControl: false,
        cooperativeGestures: true,
        dragRotate: false,
        pitchWithRotate: false,
      });
      this.map = map;
      map.addControl(new maplibre.NavigationControl({ showCompass: false, visualizePitch: false }), 'top-right');
      map.addControl(new maplibre.AttributionControl({
        compact: true,
        customAttribution: '© OpenFreeMap · © OpenMapTiles · © OpenStreetMap',
      }), 'bottom-right');
      map.on('load', () => {
        if (this.map !== map || generation !== this.mapGeneration) return;
        this.resizeMapIfReady(map);
        this.styleReady = true;
        this.mapError = null;
        if (this.styleTimeout !== null) clearTimeout(this.styleTimeout);
        this.installGeometryLayers();
        this.installChargerLayer();
        this.changeDetector.markForCheck();
      });
      map.on('error', (event) => {
        if (this.map !== map || generation !== this.mapGeneration) return;
        const message = event.error instanceof Error ? event.error.message : String(event.error ?? '');
        if (message.includes(CHARGER_LAYER_ID) || message.includes(CHARGER_SOURCE_ID)) {
          this.removeChargerArtifacts();
          this.chargerMapError = 'The map could not display charger markers. Use the station list below.';
          this.changeDetector.markForCheck();
          return;
        }
        if (message.includes(FILL_LAYER_ID) || message.includes(OUTLINE_LAYER_ID)
            || message.includes(LABEL_LAYER_ID) || message.includes(CITY_LAYER_ID)) {
          this.layersInstalled = false;
          this.removeGeometryArtifacts();
          this.geometryError = 'The map renderer rejected a DNO display layer. Region selection remains available below.';
          this.changeDetector.markForCheck();
          return;
        }
        if (this.styleReady) {
          if (this.mapError === null) {
            this.mapError = 'Some basemap tiles could not be loaded. Region data and the accessible list remain available.';
            this.changeDetector.markForCheck();
          }
        } else if (this.styleTimeout === null) {
          this.styleTimeout = setTimeout(() => {
            if (!this.styleReady && !this.destroyed) {
              this.mapError = 'The basemap could not load. The region list and forecast details are still available.';
              this.changeDetector.markForCheck();
            }
          }, 12_000);
        }
      });
      map.on('click', (event) => { if (this.map === map) this.handleMapClick(event); });
      map.on('mousemove', (event) => { if (this.map === map) this.handleMapHover(event); });
      map.on('mouseout', () => { if (this.map === map) this.clearMapHover(); });
      this.styleTimeout = setTimeout(() => {
        if (!this.styleReady && !this.destroyed && this.map === map && generation === this.mapGeneration) {
          this.mapError = 'The basemap is taking too long to respond. You can retry, or use the region list below.';
          this.changeDetector.markForCheck();
        }
      }, 12_000);
    } catch {
      if (!this.destroyed && generation === this.mapGeneration) {
        this.mapError = 'Interactive map is unavailable in this browser. The region list and forecast details remain available.';
        this.changeDetector.markForCheck();
      }
    }
  }

  private async loadGeometry(): Promise<void> {
    this.geometryLoading = true;
    this.geometryError = null;
    try {
      const response = await fetch(GEOMETRY_URL, { headers: { Accept: 'application/geo+json, application/json' } });
      if (!response.ok) throw new Error('Geometry request failed');
      const payload: unknown = await response.json();
      const geometry = validateGeometry(payload);
      if (this.destroyed) return;
      this.geometry = geometry;
      this.geometryLoading = false;
      this.installGeometryLayers();
      this.installChargerLayer();
      this.changeDetector.markForCheck();
    } catch {
      if (!this.destroyed) {
        this.geometryLoading = false;
        this.geometryError = 'DNO boundary data could not be loaded. The region list remains available.';
        this.changeDetector.markForCheck();
      }
    }
  }

  private installGeometryLayers(): void {
    if (!this.map || !this.styleReady || !this.geometry || this.layersInstalled) return;
    try {
      if (this.hasRequiredGeometryLayers()) {
        this.layersInstalled = true;
        this.updateMapValues();
        if (this.selectedCity) this.moveToCity(this.selectedCity);
        else if (!this.hasInitialFit) {
          this.fitMapToRegions(0);
          this.hasInitialFit = true;
        }
        return;
      }
      this.removeGeometryArtifacts();
      const before = this.findLabelInsertionPoint();
      this.map.addSource(FILL_SOURCE_ID, { type: 'geojson', data: this.geometry, promoteId: 'regionId' });
      this.map.addLayer({
        id: FILL_LAYER_ID,
        type: 'fill',
        source: FILL_SOURCE_ID,
        paint: {
          'fill-color': NO_DATA_COLOR,
          'fill-opacity': mapFillOpacityExpression(),
        },
      }, before);
      this.map.addLayer({
        id: OUTLINE_LAYER_ID,
        type: 'line',
        source: FILL_SOURCE_ID,
        paint: {
          'line-color': [
            'case', ['boolean', ['feature-state', 'selected'], false], '#F8FAFC',
            ['boolean', ['feature-state', 'hovered'], false], '#2DD4BF', '#B8CAD6',
          ],
          'line-width': ['case', ['boolean', ['feature-state', 'selected'], false], 2.3, 0.85],
          'line-opacity': 0.92,
        },
      }, before);
      const labels = this.makeLabelCollection();
      this.map.addSource(LABEL_SOURCE_ID, { type: 'geojson', data: labels, promoteId: 'regionId' });
      this.map.addLayer({
        id: LABEL_LAYER_ID,
        type: 'symbol',
        source: LABEL_SOURCE_ID,
        layout: {
          'text-field': ['step', ['zoom'], ['get', 'labelText'], 8, ['get', 'fullLabelText']],
          'text-font': ['Noto Sans Regular'],
          'text-size': ['interpolate', ['linear'], ['zoom'], 4, 9, 6, 11, 9, 12],
          'text-max-width': 9,
          'text-allow-overlap': false,
          'text-ignore-placement': false,
        },
        paint: {
          'text-color': ['case', ['boolean', ['feature-state', 'selected'], false], '#FFFFFF', '#E6F1F5'],
          'text-halo-color': '#080F1C',
          'text-halo-width': ['case', ['boolean', ['feature-state', 'selected'], false], 2.2, 1.7],
          'text-opacity': ['interpolate', ['linear'], ['zoom'], 3.5, 0.65, 5, 1, 11, 0.86],
        },
      }, before);

      this.map.addSource(CITY_SOURCE_ID, { type: 'geojson', data: this.makeSelectedCityCollection() });
      this.map.addLayer({
        id: CITY_LAYER_ID,
        type: 'circle',
        source: CITY_SOURCE_ID,
        paint: {
          'circle-radius': 6,
          'circle-color': '#10B981',
          'circle-stroke-color': '#F8FAFC',
          'circle-stroke-width': 2,
        },
      }, before);

      if (!this.hasRequiredGeometryLayers()) throw new Error('The DNO sources or display layers were not installed.');
      this.layersInstalled = true;
      this.updateMapValues();
      this.setFeatureStates();
      this.installChargerLayer();
      if (this.selectedCity) this.moveToCity(this.selectedCity);
      else if (!this.hasInitialFit) {
        this.fitMapToRegions(0);
        this.hasInitialFit = true;
      }
    } catch {
      this.layersInstalled = false;
      this.removeGeometryArtifacts();
      this.geometryError = 'The map could not display the DNO boundary layer. Region selection still works below.';
      this.changeDetector.markForCheck();
    }
  }

  private hasRequiredGeometryLayers(): boolean {
    if (!this.map) return false;
    return [FILL_SOURCE_ID, LABEL_SOURCE_ID, CITY_SOURCE_ID].every((id) => this.map!.getSource(id) !== undefined)
      && [FILL_LAYER_ID, OUTLINE_LAYER_ID, LABEL_LAYER_ID, CITY_LAYER_ID]
        .every((id) => this.map!.getLayer(id) !== undefined);
  }

  private findLabelInsertionPoint(): string | undefined {
    const layers = this.map?.getStyle().layers ?? [];
    const byId = layers.find((layer) => layer.id === 'place_other' && layer.type === 'symbol');
    if (byId) return byId.id;
    const placeName = layers.find((layer) => layer.type === 'symbol'
      && 'source-layer' in layer && layer['source-layer'] === 'place');
    if (placeName) return placeName.id;
    return layers.find((layer) => layer.type === 'symbol')?.id;
  }

  private removeGeometryArtifacts(): void {
    if (!this.map) return;
    for (const layerId of [CITY_LAYER_ID, LABEL_LAYER_ID, OUTLINE_LAYER_ID, FILL_LAYER_ID]) {
      try {
        if (this.map.getLayer(layerId)) this.map.removeLayer(layerId);
      } catch {
        // Keep cleanup best-effort so a partial style install can be retried.
      }
    }
    for (const sourceId of [CITY_SOURCE_ID, LABEL_SOURCE_ID, FILL_SOURCE_ID]) {
      try {
        if (this.map.getSource(sourceId)) this.map.removeSource(sourceId);
      } catch {
        // A source is removed only after its owned layers have been attempted.
      }
    }
  }

  private makeLabelCollection(): FeatureCollection<Point> {
    const features: Feature<Point>[] = (this.geometry?.features ?? []).map((feature) => {
      const region = this.regions.find((candidate) => candidate.id === feature.properties.regionId);
      return {
        type: 'Feature',
        id: feature.properties.regionId,
        geometry: { type: 'Point', coordinates: feature.properties.labelPoint },
        properties: {
          regionId: feature.properties.regionId,
          shortName: region?.shortName ?? feature.properties.name,
          labelText: this.labelText(feature.properties.regionId, region?.shortName ?? feature.properties.name),
          fullLabelText: this.labelText(feature.properties.regionId, displayNameForRegion(feature.properties.regionId)),
        },
      };
    });
    return { type: 'FeatureCollection', features };
  }

  private labelText(regionId: number, name: string): string {
    const value = this.regionValues.find((item) => item.id === regionId)?.value ?? null;
    const label = value === null ? '—' : this.metric === 'clean' ? `${Math.round(value)}%` : `${Math.round(value)}`;
    return `${name} · ${label}`;
  }

  private makeSelectedCityCollection(): FeatureCollection<Point> {
    const city = this.selectedCity;
    const features: Feature<Point>[] = city === null ? [] : [{
      type: 'Feature',
      id: city.key,
      geometry: { type: 'Point', coordinates: [city.longitude, city.latitude] },
      properties: { cityKey: city.key, name: city.name, regionId: city.regionId },
    }];
    return { type: 'FeatureCollection', features };
  }

  private updateMapValues(): void {
    if (this.map?.getLayer(FILL_LAYER_ID)) {
      this.map.setPaintProperty(FILL_LAYER_ID, 'fill-color', mapColorExpression(this.metric));
    }
    if (this.map?.getSource(LABEL_SOURCE_ID) && this.geometry) {
      const source = this.map.getSource(LABEL_SOURCE_ID) as import('maplibre-gl').GeoJSONSource;
      source.setData(this.makeLabelCollection());
    }
    if (this.map?.getSource(CITY_SOURCE_ID)) {
      const source = this.map.getSource(CITY_SOURCE_ID) as import('maplibre-gl').GeoJSONSource;
      source.setData(this.makeSelectedCityCollection());
    }
    this.setFeatureStates();
  }

  private setFeatureStates(): void {
    if (!this.map || !this.layersInstalled || !this.data) return;
    const epochIndex = Math.max(0, Math.min(this.slotIndex, this.data.timeline.length - 1));
    for (const region of this.regions) {
      const row = this.data.regions.get(region.id);
      const slot = row?.slots[epochIndex];
      const value = this.visibleMetricValue(region.id, this.rawMetricValue(slot));
      const available = value !== null;
      for (const source of [FILL_SOURCE_ID, LABEL_SOURCE_ID]) {
        this.map.setFeatureState({ source, id: region.id }, {
          value: value ?? 0,
          available,
          selected: region.id === this.selectedRegionId,
          hovered: region.id === this.hoveredFeatureId,
        });
      }
    }
  }

  private handleMapClick(event: MapMouseEvent): void {
    const chargerId = this.eventChargerId(event);
    if (chargerId !== null) {
      this.selectCharger(chargerId);
      return;
    }
    const regionId = this.eventRegionId(event);
    if (regionId === null) return;
    this.selectRegion(regionId, false);
    this.showPopup(regionId, event.lngLat);
  }

  private handleMapHover(event: MapMouseEvent): void {
    if (this.eventChargerId(event) !== null) {
      const changed = this.hoveredFeatureId !== null;
      this.hoveredFeatureId = null;
      if (changed) this.setFeatureStates();
      this.dismissPopup();
      if (this.map) this.map.getCanvas().style.cursor = 'pointer';
      return;
    }
    const regionId = this.eventRegionId(event);
    if (regionId === null) {
      this.clearMapHover();
      return;
    }
    const changed = this.hoveredFeatureId !== regionId;
    this.hoveredFeatureId = regionId;
    if (this.map) this.map.getCanvas().style.cursor = 'pointer';
    if (changed) this.setFeatureStates();
    this.showPopup(regionId, event.lngLat);
  }

  private clearMapHover(): void {
    this.hoveredFeatureId = null;
    if (this.map) this.map.getCanvas().style.cursor = '';
    if (this.popup && this.popupRegionId !== this.selectedRegionId) this.dismissPopup();
    this.setFeatureStates();
  }

  private popupRegionId: number | null = null;

  private showPopup(regionId: number, position: { lng: number; lat: number }): void {
    if (!this.map || !this.maplibre || !this.data) return;
    const value = this.regionValues.find((item) => item.id === regionId);
    if (!value) return;
    const intervalLabel = this.selectedSlotHasEnded ? ' · Historical interval' : '';
    const text = `${displayNameForRegion(regionId)} · ${this.selectedTimeLabel} · ${value.display}${intervalLabel}`;
    if (this.popup === null) this.popup = new this.maplibre.Popup({ closeButton: false, closeOnClick: false, maxWidth: '260px' });
    this.popupRegionId = regionId;
    this.popup.setLngLat(position).setText(text).addTo(this.map);
  }

  private dismissPopup(): void {
    this.popup?.remove();
    this.popup = null;
    this.popupRegionId = null;
  }

  private eventRegionId(event: MapMouseEvent): number | null {
    if (!this.map || !this.layersInstalled) return null;
    const features = this.map.queryRenderedFeatures(event.point, {
      layers: [LABEL_LAYER_ID, FILL_LAYER_ID, OUTLINE_LAYER_ID],
    });
    const feature = features.find((candidate) => candidate.layer.id === LABEL_LAYER_ID)
      ?? features.find((candidate) => candidate.layer.id === FILL_LAYER_ID || candidate.layer.id === OUTLINE_LAYER_ID);
    const raw = feature?.properties?.['regionId'] ?? feature?.id;
    const id = Number(raw);
    return Number.isInteger(id) && this.regions.some((region) => region.id === id) ? id : null;
  }

  private updateTimeIndex(): void {
    const data = this.data;
    if (!data) {
      this.slotIndex = 0;
      return;
    }
    const selectedTime = this.store.selection.slotTimestamp;
    const index = selectedTime === null ? -1 : data.timeline.indexOf(selectedTime);
    this.slotIndex = index >= 0 ? index : Math.max(0, data.epochs.findIndex((epoch) => epoch >= Date.now()));
    if (this.slotIndex === 0 && data.epochs.every((epoch) => epoch < Date.now())) this.slotIndex = data.timeline.length - 1;
  }

  private schedulePlaybackTick(): void {
    this.playTimer = setTimeout(() => {
      this.playTimer = null;
      if (!this.isPlaying || this.destroyed) return;
      if (this.slotIndex >= this.sliderMaximum) {
        this.stopPlayback();
        return;
      }
      this.store.selectSlot(this.slotIndex + 1);
      if (this.slotIndex >= this.sliderMaximum) {
        this.stopPlayback();
        return;
      }
      this.schedulePlaybackTick();
    }, PLAY_INTERVAL_MS);
  }

  private stopPlayback(): void {
    if (this.playTimer !== null) clearTimeout(this.playTimer);
    this.playTimer = null;
    this.isPlaying = false;
    this.changeDetector.markForCheck();
  }

  private refreshSnapshotAge(): void {
    this.clearAgeTimer();
    this.now = Date.now();
    if (!this.data || (typeof document !== 'undefined' && document.visibilityState !== 'visible')) return;
    const boundaries: number[] = [];
    for (const row of this.data.regions.values()) {
      for (const metadata of [row.generation, row.intensity]) {
        if (metadata.status === 'UNAVAILABLE' || metadata.fetchedAt === null) continue;
        const fetchedAt = parseLondonInstant(metadata.fetchedAt);
        if (fetchedAt === null || fetchedAt > this.now) continue;
        const refreshAt = fetchedAt + FORECAST_REFRESH_AFTER_MS;
        const expiryAt = fetchedAt + FORECAST_MAXIMUM_AGE_MS + 1;
        if (refreshAt > this.now) boundaries.push(refreshAt);
        if (expiryAt > this.now) boundaries.push(expiryAt);
      }
    }
    if (boundaries.length === 0) return;
    this.staleTimeout = setTimeout(() => {
      this.staleTimeout = null;
      this.now = Date.now();
      this.dismissPopup();
      this.updateMapValues();
      this.changeDetector.markForCheck();
      this.refreshSnapshotAge();
    }, Math.max(1, Math.min(...boundaries) - this.now));
  }

  private refreshLocalClock(): void {
    this.now = Date.now();
    this.clearClockTimer();
    this.updateMapValues();
    const selectedTime = this.selectedTime;
    const slotStart = this.data?.epochs[this.slotIndex];
    const slotEnd = slotStart === undefined ? null : slotStart + 30 * 60 * 1000;
    const slotEnded = slotEnd !== null && slotEnd <= this.now;
    if (this.lastClockObservation?.selectedTime === selectedTime
      && !this.lastClockObservation.slotEnded && slotEnded) {
      this.dismissPopup();
    }
    this.lastClockObservation = { selectedTime, slotEnded };
    if (typeof document !== 'undefined' && document.visibilityState !== 'visible') return;
    if (slotEnd !== null && slotEnd > this.now) {
      this.clockTimer = setTimeout(() => {
        this.clockTimer = null;
        this.now = Date.now();
        this.dismissPopup();
        this.changeDetector.markForCheck();
        this.refreshLocalClock();
      }, Math.max(1, slotEnd - this.now + 1));
    }
    this.changeDetector.markForCheck();
  }

  private clearClockTimer(): void {
    if (this.clockTimer !== null) clearTimeout(this.clockTimer);
    this.clockTimer = null;
  }

  private clearAgeTimer(): void {
    if (this.staleTimeout !== null) clearTimeout(this.staleTimeout);
    this.staleTimeout = null;
  }

  private observeResize(): void {
    if (typeof ResizeObserver === 'undefined') return;
    this.resizeObserver = new ResizeObserver(() => {
      if (this.map) this.resizeMapIfReady(this.map);
    });
    this.resizeObserver.observe(this.mapContainer.nativeElement);
  }

  private resizeMapIfReady(map: MapLibreMap): void {
    const { width, height } = this.mapContainer.nativeElement.getBoundingClientRect();
    if (width <= 0 || height <= 0) return;
    map.resize();
  }

  private destroyMap(): void {
    this.mapGeneration++;
    this.mapInitialization = null;
    this.dismissPopup();
    this.map?.remove();
    this.map = null;
    this.maplibre = null;
    this.layersInstalled = false;
    this.chargerLayerInstalled = false;
    this.hasInitialFit = false;
    this.styleReady = false;
    if (this.styleTimeout !== null) clearTimeout(this.styleTimeout);
    this.styleTimeout = null;
  }

  private fitMapToRegions(duration: number): void {
    if (!this.map || !this.geometry) return;
    const bounds = geometryBounds(this.geometry.features);
    if (!bounds) return;
    this.resizeMapIfReady(this.map);
    this.map.fitBounds(bounds, {
      padding: { top: 34, right: 48, bottom: 38, left: 34 },
      maxZoom: 5.4,
      duration,
    });
  }

  private fitMapToRegion(regionId: number, duration: number): void {
    if (!this.map || !this.geometry) return;
    const feature = this.geometry.features.find((item) => item.properties.regionId === regionId);
    if (!feature) return;
    const bounds = geometryBounds([feature]);
    if (!bounds) return;
    this.resizeMapIfReady(this.map);
    this.map.fitBounds(bounds, { padding: 42, maxZoom: 7.5, duration });
  }

  private moveToCity(city: DnoCity): void {
    if (!this.map || !this.styleReady || !this.layersInstalled) return;
    this.resizeMapIfReady(this.map);
    if (this.map.getSource(CITY_SOURCE_ID)) {
      const source = this.map.getSource(CITY_SOURCE_ID) as import('maplibre-gl').GeoJSONSource;
      source.setData(this.makeSelectedCityCollection());
    }
    this.map.flyTo({
      center: [city.longitude, city.latitude],
      zoom: 11.5,
      duration: this.reducedMotion ? 0 : 900,
    });
  }

  private rawMetricValue(
    slot: ValidatedRegionalForecast['slots'][number] | null | undefined,
    metric: EnergyMapMetric = this.metric,
  ): number | null {
    if (!slot) return null;
    return metric === 'clean' ? slot.cleanEnergyPercentage : slot.carbonIntensity?.forecast ?? null;
  }

  private visibleMetricValue(regionId: number, value: number | null): number | null {
    return this.metricAge(regionId).usable ? this.validMetricValue(value) : null;
  }

  private metricAge(regionId: number, metric: EnergyMapMetric = this.metric) {
    const row = this.data?.regions.get(regionId);
    const metadata = row === undefined ? null : metric === 'clean' ? row.generation : row.intensity;
    return assessRegionalMetricAge(metadata, this.now);
  }

  private validMetricValue(value: number | null, metric: EnergyMapMetric = this.metric): number | null {
    if (value === null || !Number.isFinite(value) || value < 0 || (metric === 'clean' && value > 100)) {
      return null;
    }
    return value;
  }

  private formatRegionValue(value: number | null, ageStatus: RegionalMetricFreshness): string {
    if (ageStatus === 'expired') return 'Expired';
    if (ageStatus === 'unknown') return 'Age unavailable';
    if (ageStatus === 'unavailable') return 'Unavailable';
    if (value === null) return this.selectedSlotHasEnded ? 'No data · Historical' : 'No data';
    const numeric = this.metric === 'clean'
      ? `${value.toFixed(0)}%` : `${value.toFixed(0)} gCO2/kWh`;
    if (ageStatus === 'refresh') return `${numeric} · Refresh`;
    return this.selectedSlotHasEnded ? `${numeric} · Historical` : numeric;
  }
}

function validateGeometry(payload: unknown): GeometryCollection {
  if (typeof payload !== 'object' || payload === null || !('type' in payload)
      || payload.type !== 'FeatureCollection' || !('features' in payload) || !Array.isArray(payload.features)) {
    throw new Error('Invalid boundary collection');
  }
  const features = payload.features as unknown[];
  if (features.length !== DNO_REGIONS.length) throw new Error('Unexpected DNO region count');
  const ids = new Set<number>();
  const valid = features.map((raw): GeometryFeature => {
    if (typeof raw !== 'object' || raw === null || !('id' in raw) || !('properties' in raw)
        || !('geometry' in raw) || typeof raw.properties !== 'object' || raw.properties === null) {
      throw new Error('Invalid boundary feature');
    }
    const feature = raw as Feature;
    const properties = feature.properties as Record<string, unknown>;
    const id = properties['regionId'];
    const labelPoint = properties['labelPoint'];
    if (!Number.isInteger(id) || !DNO_REGIONS.some((region) => region.id === id) || ids.has(id as number)
        || !Array.isArray(labelPoint) || labelPoint.length !== 2
        || labelPoint.some((coordinate) => typeof coordinate !== 'number' || !Number.isFinite(coordinate))
        || typeof properties['name'] !== 'string'
        || !feature.geometry || (feature.geometry.type !== 'Polygon' && feature.geometry.type !== 'MultiPolygon')) {
      throw new Error('Invalid DNO boundary properties');
    }
    ids.add(id as number);
    return { ...feature, id: id as number, properties: {
      regionId: id as number,
      name: properties['name'],
      shortName: typeof properties['shortName'] === 'string' ? properties['shortName'] : undefined,
      labelPoint: labelPoint as [number, number],
    } } as GeometryFeature;
  });
  if (ids.size !== DNO_REGIONS.length) throw new Error('Incomplete DNO boundary set');
  return { type: 'FeatureCollection', features: valid } as GeometryCollection;
}

function collectCoordinates(value: unknown, points: number[][]): void {
  if (!Array.isArray(value)) return;
  if (value.length >= 2 && typeof value[0] === 'number' && typeof value[1] === 'number') {
    points.push([value[0], value[1]]);
    return;
  }
  for (const nested of value) collectCoordinates(nested, points);
}

function geometryBounds(features: readonly GeometryFeature[]): [[number, number], [number, number]] | null {
  const points: number[][] = [];
  for (const feature of features) {
    if (feature.geometry && 'coordinates' in feature.geometry) {
      collectCoordinates(feature.geometry.coordinates, points);
    }
  }
  if (points.length === 0) return null;
  const longitudes = points.map(([longitude]) => longitude);
  const latitudes = points.map(([, latitude]) => latitude);
  return [
    [Math.min(...longitudes), Math.min(...latitudes)],
    [Math.max(...longitudes), Math.max(...latitudes)],
  ];
}

function normalizeSearchText(value: string): string {
  return value.trim().normalize('NFD').replace(/\p{Diacritic}/gu, '').toLocaleLowerCase('en-GB');
}
