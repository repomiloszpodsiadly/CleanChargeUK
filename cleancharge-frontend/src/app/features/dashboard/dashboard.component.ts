import { ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import {
  BehaviorSubject, Subject, catchError, combineLatest, distinctUntilChanged, filter, fromEvent, interval, map, of,
  startWith, switchMap, timeout, timer,
} from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import {
  DailyEnergyResponse,
  EnergyRegion,
  OptimalWindowResponse,
  ResourceState,
} from '../../core/models/energy.model';
import { EnergyApiService } from '../../core/services/energy-api.service';
import { addCalendarDays, formatLondonInstant as formatLondonTimestamp, londonDateKey } from '../../shared/london-time';
import { ChargingPlannerComponent } from './charging-planner.component';
import { EnergyDayCardComponent } from './energy-day-card.component';
import { EnergyMixVisualizationComponent } from './energy-mix-visualization.component';

const API_TIMEOUT_MS = 95_000;
const PLANNER_DEBOUNCE_MS = 180;
const CLOCK_REFRESH_MS = 30_000;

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
  imports: [CommonModule, ChargingPlannerComponent, EnergyDayCardComponent, EnergyMixVisualizationComponent],
  templateUrl: './dashboard.component.html',
  styleUrls: ['./dashboard.component.css'],
})
export class DashboardComponent implements OnInit {
  private readonly destroyRef = inject(DestroyRef);
  private readonly changeDetectorRef = inject(ChangeDetectorRef);
  private readonly regionSelection = new BehaviorSubject<number | null>(null);
  private readonly retryDailyRequest = new Subject<void>();
  private readonly plannerRequests = new Subject<PlannerRequest>();
  private readonly energyApi = inject(EnergyApiService);
  private plannerSelection: PlannerSelection = { regionId: null, hours: 3 };

  now = Date.now();
  regionsLoading = true;
  regions: EnergyRegion[] = [];
  regionError: string | null = null;
  selectedRegionId: number | null = null;
  selectedHours = 3;
  dailyState: ResourceState<DailyEnergyResponse> = { kind: 'connecting' };
  plannerState: ResourceState<OptimalWindowResponse> = { kind: 'connecting' };

  ngOnInit(): void {
    this.loadRegions();
    this.loadDailyMix();
    this.loadPlanner();
    interval(CLOCK_REFRESH_MS)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.refreshLocalClock());
    if (typeof document !== 'undefined') {
      fromEvent(document, 'visibilitychange')
        .pipe(filter(() => document.visibilityState === 'visible'), takeUntilDestroyed(this.destroyRef))
        .subscribe(() => this.refreshLocalClock());
    }
  }

  get selectedRegionName(): string {
    return this.selectedRegionId === null
      ? 'Great Britain · National'
      : this.regions.find((region) => region.id === this.selectedRegionId)?.name ?? 'Selected region';
  }

  get dailyData(): DailyEnergyResponse | null {
    return 'data' in this.dailyState ? this.dailyState.data : null;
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

  dayForDate(date: string) {
    return this.dailyData?.days.find((day) => day.date === date) ?? null;
  }

  selectRegion(regionId: number | null): void {
    if (regionId === this.selectedRegionId) return;
    this.selectedRegionId = regionId;
    this.dailyState = { kind: 'connecting' };
    this.plannerState = { kind: 'connecting' };
    this.regionSelection.next(regionId);
    this.plannerSelection = { ...this.plannerSelection, regionId };
    this.plannerRequests.next({ selection: this.plannerSelection, immediate: true, force: false });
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
  }

  retryDaily(): void {
    this.dailyState = { kind: 'connecting' };
    this.retryDailyRequest.next();
  }

  retryPlanner(): void {
    this.plannerState = { kind: 'connecting' };
    this.plannerRequests.next({ selection: this.plannerSelection, immediate: true, force: true });
  }

  retryRegions(): void {
    this.regionError = null;
    this.regionsLoading = true;
    this.fetchRegions();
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
        this.changeDetectorRef.markForCheck();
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
        this.changeDetectorRef.markForCheck();
      });
  }

  private refreshLocalClock(): void {
    this.now = Date.now();
    this.changeDetectorRef.markForCheck();
  }

  private toDailyState(data: DailyEnergyResponse): ResourceState<DailyEnergyResponse> {
    if (data.days.length === 0 || data.days.every((day) => day.status === 'UNAVAILABLE')) {
      return { kind: 'empty', data };
    }
    const hasPartialCoverage = data.currentStatus !== 'COMPLETE'
      || data.days.some((day) => day.status !== 'COMPLETE');
    return hasPartialCoverage ? { kind: 'partial', data } : { kind: 'ready', data };
  }

}
