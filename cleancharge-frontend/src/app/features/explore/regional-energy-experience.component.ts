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
  ViewChild,
  inject,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import type { Feature, FeatureCollection, Point } from 'geojson';
import type { Map as MapLibreMap, MapMouseEvent, Popup } from 'maplibre-gl';

import { EnergyMapMetric, MAP_PALETTES, colorForMetricValue } from './map-palette';
import { DNO_REGIONS } from './dno-region-catalog';
import { RegionalForecastState, RegionalForecastStore } from './regional-forecast.store';
import { ValidatedRegionalBatch, ValidatedRegionalForecast } from './regional-forecast';
import { formatLondonInstant } from '../../shared/london-time';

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

const STYLE_URL = 'https://tiles.openfreemap.org/styles/fiord';
const GEOMETRY_URL = '/maps/dno-regions.geojson';
const MAP_WORKER_URL = '/assets/maplibre-gl-worker.mjs';
const PLAY_INTERVAL_MS = 850;
const LOCAL_STALE_AFTER_MS = 5 * 60 * 1000;
const FILL_SOURCE_ID = 'cleancharge-dno-regions';
const LABEL_SOURCE_ID = 'cleancharge-dno-labels';
const FILL_LAYER_ID = 'cleancharge-dno-fill';
const OUTLINE_LAYER_ID = 'cleancharge-dno-outline';
const LABEL_LAYER_ID = 'cleancharge-dno-labels';

@Component({
  selector: 'app-regional-energy-experience',
  standalone: true,
  imports: [CommonModule, DecimalPipe],
  templateUrl: './regional-energy-experience.component.html',
})
export class RegionalEnergyExperienceComponent implements AfterViewInit, OnDestroy {
  @Input() expanded = false;
  @Output() planInRegion = new EventEmitter<number>();
  @ViewChild('mapContainer', { static: true }) private mapContainer!: ElementRef<HTMLDivElement>;

  private readonly store = inject(RegionalForecastStore);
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
  private destroyed = false;
  private layersInstalled = false;
  private hasFitGeometry = false;
  private styleReady = false;
  private hoveredFeatureId: number | null = null;
  private reducedMotion = false;

  state: RegionalForecastState = { kind: 'connecting' };
  selectedRegionId = 13;
  metric: EnergyMapMetric = 'clean';
  slotIndex = 0;
  mapError: string | null = null;
  geometryLoading = true;
  geometryError: string | null = null;
  isPlaying = false;
  snapshotIsLocallyStale = false;
  reducedMotionNotice = false;
  now = Date.now();

  readonly regions = DNO_REGIONS;
  readonly palettes = MAP_PALETTES;

  ngAfterViewInit(): void {
    this.reducedMotion = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    this.store.state$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((state) => {
        this.state = state;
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
        this.updateTimeIndex();
        this.refreshLocalClock();
        this.dismissPopup();
        this.updateMapValues();
        this.changeDetector.markForCheck();
      });
    this.store.load().pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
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
    if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', this.handleVisibilityChange);
    if (typeof window !== 'undefined') window.removeEventListener('pagehide', this.handlePageHide);
    this.dismissPopup();
    this.map?.remove();
    this.map = null;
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
    return this.regions.find((region) => region.id === this.selectedRegionId)?.name ?? 'Selected region';
  }

  get selectedRegionData(): ValidatedRegionalForecast | null {
    return this.data?.regions.get(this.selectedRegionId) ?? null;
  }

  get selectedSlot() {
    return this.selectedRegionData?.slots[this.slotIndex] ?? null;
  }

  get currentMetricValue(): number | null {
    if (this.metric === 'clean') return this.selectedSlot?.cleanEnergyPercentage ?? null;
    return this.selectedSlot?.carbonIntensity?.forecast ?? null;
  }

  get currentMetricLabel(): string {
    return this.metric === 'clean' ? 'Clean energy share' : 'Carbon intensity forecast';
  }

  get currentMetricValueLabel(): string {
    const value = this.currentMetricValue;
    if (value === null) return 'No data for this half-hour';
    return this.metric === 'clean'
      ? `${value.toFixed(1)}%`
      : `${value.toFixed(value % 1 === 0 ? 0 : 1)} gCO2/kWh`;
  }

  get selectedRegionMetadata() {
    return this.metric === 'clean' ? this.selectedRegionData?.generation ?? null : this.selectedRegionData?.intensity ?? null;
  }

  get selectedIntensityActual(): number | null {
    return this.selectedSlot?.carbonIntensity?.actual ?? null;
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

  get isStale(): boolean {
    return this.snapshotIsLocallyStale || this.selectedRegionMetadata?.freshness === 'STALE';
  }

  get regionValues(): { id: number; name: string; value: number | null; color: string; display: string }[] {
    return this.regions.map((region) => {
      const row = this.data?.regions.get(region.id);
      const slot = row?.slots[this.slotIndex];
      const value = this.metric === 'clean' ? slot?.cleanEnergyPercentage ?? null : slot?.carbonIntensity?.forecast ?? null;
      return {
        id: region.id,
        name: region.name,
        value,
        color: colorForMetricValue(this.metric, value),
        display: value === null ? 'No data' : this.metric === 'clean'
          ? `${value.toFixed(0)}%` : `${value.toFixed(0)} gCO2/kWh`,
      };
    });
  }

  selectRegion(regionId: number): void {
    this.store.selectRegion(regionId);
    this.setFeatureStates();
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

  private readonly handleVisibilityChange = (): void => {
    if (document.visibilityState !== 'visible') this.stopPlayback();
    else this.refreshLocalClock();
  };

  private readonly handlePageHide = (): void => this.stopPlayback();

  private async createMap(): Promise<void> {
    if (this.destroyed || this.map !== null) return;
    try {
      const maplibre = await import('maplibre-gl');
      if (this.destroyed) return;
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
        this.styleReady = true;
        this.mapError = null;
        if (this.styleTimeout !== null) clearTimeout(this.styleTimeout);
        this.installGeometryLayers();
        this.changeDetector.markForCheck();
      });
      map.on('error', () => {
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
      map.on('click', (event) => this.handleMapClick(event));
      map.on('mousemove', (event) => this.handleMapHover(event));
      map.on('mouseout', () => this.clearMapHover());
      map.on('zoomend', () => map.resize());
      this.styleTimeout = setTimeout(() => {
        if (!this.styleReady && !this.destroyed) {
          this.mapError = 'The basemap is taking too long to respond. You can retry, or use the region list below.';
          this.changeDetector.markForCheck();
        }
      }, 12_000);
    } catch {
      if (!this.destroyed) {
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
      const before = this.map.getLayer('place_other') ? 'place_other' : undefined;
      this.map.addSource(FILL_SOURCE_ID, { type: 'geojson', data: this.geometry, promoteId: 'regionId' });
      this.map.addLayer({
        id: FILL_LAYER_ID,
        type: 'fill',
        source: FILL_SOURCE_ID,
        paint: {
          'fill-color': '#64748B',
          'fill-opacity': [
            'case',
            ['boolean', ['feature-state', 'available'], false],
            ['case',
              ['boolean', ['feature-state', 'selected'], false],
              ['interpolate', ['linear'], ['zoom'], 3.5, 0.68, 7, 0.58, 12, 0.44],
              ['boolean', ['feature-state', 'hovered'], false],
              ['interpolate', ['linear'], ['zoom'], 3.5, 0.64, 7, 0.54, 12, 0.4],
              ['interpolate', ['linear'], ['zoom'], 3.5, 0.54, 7, 0.42, 12, 0.24]],
            ['interpolate', ['linear'], ['zoom'], 3.5, 0.28, 7, 0.22, 12, 0.12],
          ],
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
          'text-field': ['get', 'labelText'],
          'text-font': ['Open Sans Regular'],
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
      this.layersInstalled = true;
      this.updateMapValues();
      this.setFeatureStates();
      this.fitMapToRegions(0);
    } catch {
      this.geometryError = 'The map could not display the DNO boundary layer. Region selection still works below.';
      this.changeDetector.markForCheck();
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

  private updateMapValues(): void {
    if (this.map?.getLayer(FILL_LAYER_ID)) {
      this.map.setPaintProperty(FILL_LAYER_ID, 'fill-color', [
        'case',
        ['boolean', ['feature-state', 'available'], false],
        ['interpolate', ['linear'], ['feature-state', 'value'],
          ...MAP_PALETTES[this.metric].flatMap((stop) => [stop.value, stop.color])],
        '#64748B',
      ]);
    }
    if (this.map?.getSource(LABEL_SOURCE_ID) && this.geometry) {
      const source = this.map.getSource(LABEL_SOURCE_ID) as import('maplibre-gl').GeoJSONSource;
      source.setData(this.makeLabelCollection());
    }
    this.setFeatureStates();
  }

  private setFeatureStates(): void {
    if (!this.map || !this.layersInstalled || !this.data) return;
    const epochIndex = Math.max(0, Math.min(this.slotIndex, this.data.timeline.length - 1));
    for (const region of this.regions) {
      const row = this.data.regions.get(region.id);
      const slot = row?.slots[epochIndex];
      const value = this.metric === 'clean' ? slot?.cleanEnergyPercentage ?? null : slot?.carbonIntensity?.forecast ?? null;
      const available = value !== null && Number.isFinite(value) && value >= 0
        && (this.metric !== 'clean' || value <= 100);
      for (const source of [FILL_SOURCE_ID, LABEL_SOURCE_ID]) {
        this.map.setFeatureState({ source, id: region.id }, {
          value: available ? value : 0,
          available,
          selected: region.id === this.selectedRegionId,
          hovered: region.id === this.hoveredFeatureId,
        });
      }
    }
  }

  private handleMapClick(event: MapMouseEvent): void {
    const regionId = this.eventRegionId(event);
    if (regionId === null) return;
    this.selectRegion(regionId);
    this.showPopup(regionId, event.lngLat);
  }

  private handleMapHover(event: MapMouseEvent): void {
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
    const region = this.regions.find((item) => item.id === regionId);
    if (!region) return;
    const value = this.regionValues.find((item) => item.id === regionId);
    const valueText = value?.value === null || value?.value === undefined ? 'No data'
      : this.metric === 'clean' ? `${value.value.toFixed(1)}%` : `${value.value.toFixed(value.value % 1 === 0 ? 0 : 1)} gCO2/kWh`;
    const text = `${region.name} · ${this.selectedTimeLabel} · ${valueText}`;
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
    const receivedAt = this.data?.receivedAt;
    this.snapshotIsLocallyStale = receivedAt !== undefined && Date.now() - receivedAt >= LOCAL_STALE_AFTER_MS;
    if (receivedAt !== undefined && !this.snapshotIsLocallyStale) {
      this.staleTimeout = setTimeout(() => {
        this.snapshotIsLocallyStale = true;
        this.changeDetector.markForCheck();
      }, Math.max(1, receivedAt + LOCAL_STALE_AFTER_MS - Date.now()));
    }
  }

  private refreshLocalClock(): void {
    this.now = Date.now();
    this.clearClockTimer();
    const slotStart = this.data?.epochs[this.slotIndex];
    const slotEnd = slotStart === undefined ? null : slotStart + 30 * 60 * 1000;
    if (slotEnd !== null && slotEnd > this.now) {
      this.clockTimer = setTimeout(() => {
        this.now = Date.now();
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
    this.resizeObserver = new ResizeObserver(() => this.map?.resize());
    this.resizeObserver.observe(this.mapContainer.nativeElement);
  }

  private destroyMap(): void {
    this.dismissPopup();
    this.map?.remove();
    this.map = null;
    this.maplibre = null;
    this.layersInstalled = false;
    this.hasFitGeometry = false;
    this.styleReady = false;
    if (this.styleTimeout !== null) clearTimeout(this.styleTimeout);
    this.styleTimeout = null;
  }

  private fitMapToRegions(duration: number): void {
    if (!this.map || !this.geometry || (this.hasFitGeometry && duration === 0)) return;
    const points: number[][] = [];
    for (const feature of this.geometry.features) {
      if (feature.geometry && 'coordinates' in feature.geometry) collectCoordinates(feature.geometry.coordinates, points);
    }
    if (points.length === 0) return;
    const longitudes = points.map(([longitude]) => longitude);
    const latitudes = points.map(([, latitude]) => latitude);
    const bounds: [[number, number], [number, number]] = [
      [Math.min(...longitudes), Math.min(...latitudes)],
      [Math.max(...longitudes), Math.max(...latitudes)],
    ];
    this.map.fitBounds(bounds, {
      padding: { top: 34, right: 48, bottom: 38, left: 34 },
      maxZoom: 5.4,
      duration,
    });
    this.hasFitGeometry = true;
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
