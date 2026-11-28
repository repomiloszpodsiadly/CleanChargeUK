import { Injectable, inject } from '@angular/core';
import { Observable, BehaviorSubject, catchError, finalize, map, of, shareReplay, tap, timeout } from 'rxjs';

import { RegionalEnergyForecastBatch } from '../../core/models/energy.model';
import { EnergyApiService } from '../../core/services/energy-api.service';
import { FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';
import { DNO_REGION_BY_ID } from './dno-region-catalog';
import { DNO_CITY_BY_KEY } from './dno-city-catalog';
import { EnergyMapMetric } from './map-palette';
import { RegionalForecastValidationError, ValidatedRegionalBatch, validateRegionalForecastBatch } from './regional-forecast';

export interface RegionalMapSelection {
  regionId: number;
  metric: EnergyMapMetric;
  slotTimestamp: string | null;
  cityKey: string | null;
}

export type RegionalForecastState =
  | { kind: 'connecting' | 'loading'; data?: ValidatedRegionalBatch }
  | { kind: 'ready' | 'partial' | 'empty'; data: ValidatedRegionalBatch }
  | { kind: 'error'; message: string; data?: ValidatedRegionalBatch };

const REQUEST_TIMEOUT_MS = 25_000;

@Injectable({ providedIn: 'root' })
export class RegionalForecastStore {
  private readonly api = inject(EnergyApiService);
  private readonly stateSubject = new BehaviorSubject<RegionalForecastState>({ kind: 'connecting' });
  private readonly selectionSubject = new BehaviorSubject<RegionalMapSelection>({
    regionId: 13,
    metric: 'clean',
    slotTimestamp: null,
    cityKey: null,
  });
  private inFlight$: Observable<RegionalForecastState> | null = null;
  private inFlightId = 0;
  private cached: ValidatedRegionalBatch | null = null;

  readonly state$ = this.stateSubject.asObservable();
  readonly selection$ = this.selectionSubject.asObservable();

  get state(): RegionalForecastState {
    return this.stateSubject.value;
  }

  get selection(): RegionalMapSelection {
    return this.selectionSubject.value;
  }

  load(force = false): Observable<RegionalForecastState> {
    if (this.inFlight$ !== null) return this.inFlight$;
    if (!force && this.cached !== null && Date.now() - this.cached.receivedAt < FORECAST_REFRESH_AFTER_MS) {
      const state = this.toState(this.cached);
      this.stateSubject.next(state);
      return of(state);
    }

    const requestId = ++this.inFlightId;
    this.stateSubject.next({ kind: 'loading', ...(this.cached === null ? {} : { data: this.cached }) });
    const request$ = this.api.getRegionalForecastBatch().pipe(
      timeout({ first: REQUEST_TIMEOUT_MS }),
      map((response: RegionalEnergyForecastBatch) => validateRegionalForecastBatch(response)),
      tap((batch) => {
        this.cached = batch;
        this.reconcileTimeSelection(batch);
        this.stateSubject.next(this.toState(batch));
      }),
      map((batch) => this.toState(batch)),
      catchError((error: unknown) => {
        const message = error instanceof RegionalForecastValidationError
          ? error.message
          : 'The regional energy forecast is temporarily unavailable.';
        const state: RegionalForecastState = {
          kind: 'error',
          message,
          ...(this.cached === null ? {} : { data: this.cached }),
        };
        this.stateSubject.next(state);
        return of(state);
      }),
      finalize(() => {
        if (this.inFlightId === requestId) this.inFlight$ = null;
      }),
      shareReplay({ bufferSize: 1, refCount: false }),
    );
    this.inFlight$ = request$;
    return request$;
  }

  selectRegion(regionId: number): void {
    if (!DNO_REGION_BY_ID.has(regionId)) return;
    if (regionId === this.selection.regionId && this.selection.cityKey === null) return;
    this.selectionSubject.next({ ...this.selection, regionId, cityKey: null });
  }

  selectCity(regionId: number, cityKey: string): void {
    const city = DNO_CITY_BY_KEY.get(cityKey);
    if (city === undefined || city.regionId !== regionId || !DNO_REGION_BY_ID.has(regionId)) return;
    if (this.selection.regionId === regionId && this.selection.cityKey === cityKey) return;
    this.selectionSubject.next({ ...this.selection, regionId, cityKey });
  }

  selectMetric(metric: EnergyMapMetric): void {
    if (metric === this.selection.metric) return;
    this.selectionSubject.next({ ...this.selection, metric });
  }

  selectSlot(index: number): void {
    const data = this.data;
    if (data === null || !Number.isInteger(index) || index < 0 || index >= data.timeline.length) return;
    const slotTimestamp = data.timeline[index];
    if (slotTimestamp !== this.selection.slotTimestamp) {
      this.selectionSubject.next({ ...this.selection, slotTimestamp });
    }
  }

  get data(): ValidatedRegionalBatch | null {
    const current = this.stateSubject.value;
    return 'data' in current ? current.data ?? null : null;
  }

  private reconcileTimeSelection(batch: ValidatedRegionalBatch): void {
    const selectedTime = this.selection.slotTimestamp;
    let index = selectedTime === null ? -1 : batch.timeline.indexOf(selectedTime);
    if (index < 0) {
      index = batch.epochs.findIndex((epoch) => epoch >= Date.now());
      if (index < 0) index = batch.timeline.length - 1;
    }
    this.selectionSubject.next({ ...this.selection, slotTimestamp: batch.timeline[index] });
  }

  private toState(batch: ValidatedRegionalBatch): RegionalForecastState {
    let generationValues = 0;
    let intensityValues = 0;
    let partial = batch.issues.length > 0;
    for (const region of batch.regions.values()) {
      if (region.generation.status !== 'COMPLETE' || region.generation.freshness === 'STALE'
          || region.generation.validSlots < region.generation.expectedSlots) partial = true;
      if (region.intensity.status !== 'COMPLETE' || region.intensity.freshness === 'STALE'
          || region.intensity.validSlots < region.intensity.expectedSlots) partial = true;
      for (const slot of region.slots) {
        if (slot.cleanEnergyPercentage !== null) generationValues++;
        if (slot.carbonIntensity?.forecast !== null && slot.carbonIntensity?.forecast !== undefined) intensityValues++;
      }
    }
    if (generationValues === 0 && intensityValues === 0) return { kind: 'empty', data: batch };
    return partial ? { kind: 'partial', data: batch } : { kind: 'ready', data: batch };
  }
}
