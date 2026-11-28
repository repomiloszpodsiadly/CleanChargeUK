import { afterNextRender, ChangeDetectorRef, Component, DestroyRef, Injector, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ActivatedRoute } from '@angular/router';
import {
  BehaviorSubject, Subject, catchError, combineLatest, distinctUntilChanged, filter, fromEvent, map, of,
  startWith, switchMap, timeout, timer,
} from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import {
  DailyEnergyResponse,
  EnergyForecastResponse,
  EnergyRegion,
  OptimalWindowResponse,
  ResourceState,
} from '../../core/models/energy.model';
import { EnergyApiService } from '../../core/services/energy-api.service';
import {
  addCalendarDays,
  formatLondonInstant as formatLondonTimestamp,
  halfHourSnapshotEnd,
  londonDateKey,
  nextLondonMidnight,
  parseLondonInstant,
} from '../../shared/london-time';
import { FORECAST_MAXIMUM_AGE_MS, FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';
import { ChargingPlannerComponent } from './charging-planner.component';
import { EnergyDayCardComponent } from './energy-day-card.component';
import { EnergyMixVisualizationComponent } from './energy-mix-visualization.component';
import { EnergyForecastChartComponent } from './energy-forecast-chart.component';
import { RegionalEnergyExperienceComponent } from '../explore/regional-energy-experience.component';
import { DNO_REGION_BY_ID } from '../explore/dno-region-catalog';

const API_TIMEOUT_MS = 25_000;
const PLANNER_DEBOUNCE_MS = 180;

interface PlannerSelection {
  regionId: number | null;
  hours: number;
}

interface PlannerRequest {
  selection: PlannerSelection;
  immediate: boolean;
  force: boolean;
}

@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [
    CommonModule,
    ChargingPlannerComponent,
    EnergyDayCardComponent,
    EnergyMixVisualizationComponent,
    EnergyForecastChartComponent,
    RegionalEnergyExperienceComponent,
  ],
  templateUrl: './dashboard.component.html',
  styleUrls: ['./dashboard.component.css'],
})
export class DashboardComponent implements OnInit {
  private readonly destroyRef = inject(DestroyRef);
  private readonly changeDetectorRef = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);
  private readonly regionSelection = new BehaviorSubject<number | null>(null);
  private readonly retryDailyRequest = new Subject<void>();
  private readonly retryForecastRequest = new Subject<void>();
  private readonly plannerRequests = new Subject<PlannerRequest>();
  private readonly energyApi = inject(EnergyApiService);
  private readonly route = inject(ActivatedRoute);
  private plannerSelection: PlannerSelection = { regionId: null, hours: 3 };
  private clockTimer: ReturnType<typeof setTimeout> | null = null;

  now = Date.now();
  regionsLoading = true;
  regions: EnergyRegion[] = [];
  regionError: string | null = null;
  selectedRegionId: number | null = null;
  selectedHours = 3;
  dailyState: ResourceState<DailyEnergyResponse> = { kind: 'connecting' };
  forecastState: ResourceState<EnergyForecastResponse> = { kind: 'connecting' };
  plannerState: ResourceState<OptimalWindowResponse> = { kind: 'connecting' };

  ngOnInit(): void {
    const queryRegion = this.route.snapshot.queryParamMap.get('regionId');
    const requestedRegionId = queryRegion === null ? null : Number(queryRegion);
    if (Number.isInteger(requestedRegionId) && requestedRegionId !== null && DNO_REGION_BY_ID.has(requestedRegionId)) {
      this.selectedRegionId = requestedRegionId;
      this.plannerSelection = { ...this.plannerSelection, regionId: requestedRegionId };
      this.regionSelection.next(requestedRegionId);
      this.focusPlannerAfterRender();
    }
    this.loadRegions();
    this.loadDailyMix();
    this.loadForecast();
    this.loadPlanner();
    this.destroyRef.onDestroy(() => this.clearClockTimer());
    if (typeof document !== 'undefined') {
      fromEvent(document, 'visibilitychange')
        .pipe(filter(() => document.visibilityState === 'visible'), takeUntilDestroyed(this.destroyRef))
        .subscribe(() => this.refreshLocalClock());
    }
    this.refreshLocalClock();
  }

  get selectedRegionName(): string {
    return this.selectedRegionId === null
      ? 'Great Britain · National'
      : this.regions.find((region) => region.id === this.selectedRegionId)?.name ?? 'Selected region';
  }

  get dailyData(): DailyEnergyResponse | null {
    return 'data' in this.dailyState ? this.dailyState.data : null;
  }

  get forecastData(): EnergyForecastResponse | null {
    return 'data' in this.forecastState ? this.forecastState.data : null;
  }

  get displayDates(): string[] {
    const data = this.dailyData;
    if (data === null) return [];
    const first = londonDateKey(data.asOf);
    if (first === null) return [];
    const second = addCalendarDays(first, 1);
    const third = addCalendarDays(first, 2);
    return second === null || third === null ? [] : [first, second, third];
  }

  get currentSnapshotExpired(): boolean {
    const data = this.dailyData;
    if (data === null || data.currentStatus !== 'COMPLETE') return false;
    const slotEnd = halfHourSnapshotEnd(data.asOf);
    return slotEnd === null || this.now >= slotEnd;
  }

  get dailySnapshotIsForToday(): boolean {
    const data = this.dailyData;
    if (data === null) return true;
    const snapshotDate = londonDateKey(data.asOf);
    const today = londonDateKey(new Date(this.now).toISOString());
    return snapshotDate !== null && snapshotDate === today;
  }

  get dailySnapshotHeading(): string {
    if (this.dailyData === null || this.dailySnapshotIsForToday) return 'Today and the next two days';
    const snapshotDate = londonDateKey(this.dailyData.asOf);
    return snapshotDate === null ? 'Snapshot dates with unknown timestamp' : `Snapshot dates from ${snapshotDate}`;
  }

  get dailySnapshotIsStale(): boolean {
    return this.dailyData !== null && !this.dailySnapshotIsForToday;
  }

  dayForDate(date: string) {
    return this.dailyData?.days.find((day) => day.date === date) ?? null;
  }

  selectRegion(regionId: number | null): void {
    if (regionId === this.selectedRegionId) return;
    this.selectedRegionId = regionId;
    this.dailyState = { kind: 'connecting' };
    this.forecastState = { kind: 'connecting' };
    this.plannerState = { kind: 'connecting' };
    this.regionSelection.next(regionId);
    this.plannerSelection = { ...this.plannerSelection, regionId };
    this.plannerRequests.next({ selection: this.plannerSelection, immediate: true, force: false });
    this.refreshLocalClock();
  }

  onRegionChange(event: Event): void {
    const value = (event.target as HTMLSelectElement).value;
    if (value === 'national') {
      this.selectRegion(null);
      return;
    }
    const id = Number(value);
    if (Number.isInteger(id) && this.regions.some((region) => region.id === id)) this.selectRegion(id);
  }

  onHoursChange(hours: number): void {
    if (!Number.isInteger(hours) || hours < 1 || hours > 6 || hours === this.selectedHours) return;
    this.selectedHours = hours;
    this.plannerState = { kind: 'connecting' };
    this.plannerSelection = { ...this.plannerSelection, hours };
    this.plannerRequests.next({ selection: this.plannerSelection, immediate: false, force: false });
    this.refreshLocalClock();
  }

  retryDaily(): void {
    this.dailyState = { kind: 'connecting' };
    this.retryDailyRequest.next();
    this.refreshLocalClock();
  }

  retryPlanner(): void {
    this.plannerState = { kind: 'connecting' };
    this.plannerRequests.next({ selection: this.plannerSelection, immediate: true, force: true });
    this.refreshLocalClock();
  }

  retryForecast(): void {
    this.forecastState = { kind: 'connecting' };
    this.retryForecastRequest.next();
  }

  retryRegions(): void {
    this.regionError = null;
    this.regionsLoading = true;
    this.fetchRegions();
  }

  planInRegion(regionId: number): void {
    if (!DNO_REGION_BY_ID.has(regionId)) return;
    this.selectRegion(regionId);
    this.focusPlannerAfterRender();
  }

  formatLondonInstant(value: string): string {
    return formatLondonTimestamp(value);
  }

  private loadRegions(): void {
    this.fetchRegions();
  }

  private fetchRegions(): void {
    this.regionsLoading = true;
    this.energyApi
      .getRegions()
      .pipe(
        timeout({ first: API_TIMEOUT_MS }),
        catchError(() => {
          this.regionError = 'The region list is temporarily unavailable.';
          return of([] as EnergyRegion[]);
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((regions) => {
        this.regions = regions;
        this.regionsLoading = false;
        this.changeDetectorRef.markForCheck();
      });
  }

  private loadDailyMix(): void {
    combineLatest([this.regionSelection, this.retryDailyRequest.pipe(startWith(undefined))])
      .pipe(
        switchMap(([regionId]) =>
          this.energyApi.getDaily(regionId).pipe(
            timeout({ first: API_TIMEOUT_MS }),
            map((data) => this.toDailyState(data)),
            catchError(() =>
              of({ kind: 'error', message: 'Energy data is temporarily unavailable.' } as ResourceState<DailyEnergyResponse>),
            ),
            startWith({ kind: 'connecting' } as ResourceState<DailyEnergyResponse>),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((state) => {
        this.dailyState = state;
        this.refreshLocalClock();
      });
  }

  private loadForecast(): void {
    combineLatest([this.regionSelection, this.retryForecastRequest.pipe(startWith(undefined))])
      .pipe(
        switchMap(([regionId]) =>
          this.energyApi.getForecast(regionId).pipe(
            timeout({ first: API_TIMEOUT_MS }),
            map((data) => this.toForecastState(data)),
            catchError(() => of({
              kind: 'error', message: 'The energy forecast is temporarily unavailable.',
            } as ResourceState<EnergyForecastResponse>)),
            startWith({ kind: 'connecting' } as ResourceState<EnergyForecastResponse>),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((state) => {
        this.forecastState = state;
        this.refreshLocalClock();
      });
  }

  private loadPlanner(): void {
    const sameSelection = (left: PlannerSelection, right: PlannerSelection) =>
      left.regionId === right.regionId && left.hours === right.hours;
    this.plannerRequests
      .pipe(
        startWith({ selection: this.plannerSelection, immediate: true, force: false } as PlannerRequest),
        distinctUntilChanged((previous, current) => !current.force
          && sameSelection(previous.selection, current.selection)),
        switchMap((request) => {
          const selection$ = request.immediate
            ? of(request.selection)
            : timer(PLANNER_DEBOUNCE_MS).pipe(map(() => request.selection));
          return selection$.pipe(
            switchMap(({ regionId, hours }) =>
              this.energyApi.getOptimalWindow(hours, regionId).pipe(
                timeout({ first: API_TIMEOUT_MS }),
                map((data) => ({ kind: 'ready', data }) as ResourceState<OptimalWindowResponse>),
                catchError(() =>
                  of({ kind: 'error', message: 'The planner is temporarily unavailable.' } as ResourceState<OptimalWindowResponse>),
                ),
              ),
            ),
            startWith({ kind: 'connecting' } as ResourceState<OptimalWindowResponse>),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((state) => {
        this.plannerState = state;
        this.refreshLocalClock();
      });
  }

  private refreshLocalClock(): void {
    this.now = Date.now();
    this.changeDetectorRef.markForCheck();
    this.scheduleNextClockRefresh();
  }

  private focusPlannerAfterRender(): void {
    afterNextRender(() => {
      if (typeof document === 'undefined') return;
      const planner = document.getElementById('planner-panel');
      if (planner === null) return;
      const reducedMotion = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
        && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      planner.scrollIntoView?.({ behavior: reducedMotion ? 'auto' : 'smooth', block: 'center' });
      planner.focus({ preventScroll: true });
    }, { injector: this.injector });
  }

  private scheduleNextClockRefresh(): void {
    this.clearClockTimer();
    const boundaries: number[] = [];
    const midnight = this.dailyData === null ? null : nextLondonMidnight(this.now);
    if (midnight !== null) boundaries.push(midnight);

    const daily = this.dailyData;
    if (daily?.currentStatus === 'COMPLETE') {
      const slotEnd = halfHourSnapshotEnd(daily.asOf);
      if (slotEnd !== null && slotEnd > this.now) boundaries.push(slotEnd);
    }

    if (this.plannerState.kind === 'ready') {
      const data = this.plannerState.data;
      if (data.status === 'AVAILABLE') {
        const start = parseLondonInstant(data.start);
        if (start !== null && start > this.now) boundaries.push(start);
      } else {
        const snapshotEnd = halfHourSnapshotEnd(data.asOf);
        if (snapshotEnd !== null && snapshotEnd > this.now) boundaries.push(snapshotEnd);
      }
    }

    const forecast = this.forecastData;
    if (forecast !== null) {
      for (const fetchedAtValue of [forecast.generation.fetchedAt, forecast.intensity.fetchedAt]) {
        this.addForecastAgeBoundaries(boundaries, fetchedAtValue);
      }
      const timelineEnd = parseLondonInstant(forecast.to);
      if (timelineEnd !== null && timelineEnd > this.now) boundaries.push(timelineEnd);
    }

    if (this.plannerState.kind === 'ready') {
      this.addForecastAgeBoundaries(boundaries, this.plannerState.data.generationProvenance?.fetchedAt ?? null);
      this.addForecastAgeBoundaries(boundaries, this.plannerState.data.intensityProvenance?.fetchedAt ?? null);
    }

    if (boundaries.length === 0) return;
    const nextBoundary = Math.min(...boundaries);
    this.clockTimer = setTimeout(() => this.refreshLocalClock(), Math.max(1, nextBoundary - this.now));
  }

  private clearClockTimer(): void {
    if (this.clockTimer !== null) clearTimeout(this.clockTimer);
    this.clockTimer = null;
  }

  private addForecastAgeBoundaries(boundaries: number[], fetchedAtValue: string | null): void {
    const fetchedAt = fetchedAtValue === null ? null : parseLondonInstant(fetchedAtValue);
    if (fetchedAt === null) return;
    const refreshBoundary = fetchedAt + FORECAST_REFRESH_AFTER_MS;
    const expiryBoundary = fetchedAt + FORECAST_MAXIMUM_AGE_MS + 1;
    if (refreshBoundary > this.now) boundaries.push(refreshBoundary);
    if (expiryBoundary > this.now) boundaries.push(expiryBoundary);
  }

  private toDailyState(data: DailyEnergyResponse): ResourceState<DailyEnergyResponse> {
    if (data.days.length === 0 || data.days.every((day) => day.status === 'UNAVAILABLE')) {
      return { kind: 'empty', data };
    }
    const hasPartialCoverage = data.currentStatus !== 'COMPLETE'
      || data.days.some((day) => day.status !== 'COMPLETE');
    return hasPartialCoverage ? { kind: 'partial', data } : { kind: 'ready', data };
  }

  private toForecastState(data: EnergyForecastResponse): ResourceState<EnergyForecastResponse> {
    if (data.generation.validSlots === 0 && data.intensity.validSlots === 0) {
      return { kind: 'empty', data };
    }
    const hasPartialQuality = data.generation.status !== 'COMPLETE'
      || data.intensity.status !== 'COMPLETE'
      || data.generation.freshness === 'STALE'
      || data.intensity.freshness === 'STALE';
    return hasPartialQuality ? { kind: 'partial', data } : { kind: 'ready', data };
  }

}
