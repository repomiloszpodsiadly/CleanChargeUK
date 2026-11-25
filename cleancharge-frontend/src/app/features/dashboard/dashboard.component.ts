import { ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { BehaviorSubject, Subject, catchError, combineLatest, map, of, startWith, switchMap, timeout } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import {
  DailyEnergyResponse,
  EnergyRegion,
  OptimalWindowResponse,
  ResourceState,
} from '../../core/models/energy.model';
import { EnergyApiService } from '../../core/services/energy-api.service';
import { ChargingPlannerComponent } from './charging-planner.component';
import { EnergyDayCardComponent } from './energy-day-card.component';
import { EnergyMixVisualizationComponent } from './energy-mix-visualization.component';

const API_TIMEOUT_MS = 95_000;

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
  private readonly hoursSelection = new BehaviorSubject(3);
  private readonly retryDailyRequest = new Subject<void>();
  private readonly retryPlannerRequest = new Subject<void>();
  private readonly energyApi = inject(EnergyApiService);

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
    const first = this.londonDateKey(data.asOf);
    return [first, this.addCalendarDays(first, 1), this.addCalendarDays(first, 2)];
  }

  dayForDate(date: string) {
    return this.dailyData?.days.find((day) => day.date === date) ?? null;
  }

  selectRegion(regionId: number | null): void {
    this.selectedRegionId = regionId;
    this.dailyState = { kind: 'connecting' };
    this.plannerState = { kind: 'connecting' };
    this.regionSelection.next(regionId);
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
    this.selectedHours = hours;
    this.plannerState = { kind: 'connecting' };
    this.hoursSelection.next(hours);
  }

  retryDaily(): void {
    this.dailyState = { kind: 'connecting' };
    this.retryDailyRequest.next();
  }

  retryPlanner(): void {
    this.plannerState = { kind: 'connecting' };
    this.retryPlannerRequest.next();
  }

  retryRegions(): void {
    this.regionError = null;
    this.regionsLoading = true;
    this.fetchRegions();
  }

  formatLondonInstant(value: string): string {
    const instant = new Date(value);
    if (Number.isNaN(instant.getTime())) return 'Unknown time';
    return new Intl.DateTimeFormat('en-GB', {
      timeZone: 'Europe/London',
      weekday: 'short',
      day: '2-digit',
      month: 'short',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    }).format(instant);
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
    combineLatest([
      this.regionSelection,
      this.hoursSelection,
      this.retryPlannerRequest.pipe(startWith(undefined)),
    ])
      .pipe(
        switchMap(([regionId, hours]) =>
          this.energyApi.getOptimalWindow(hours, regionId).pipe(
            timeout({ first: API_TIMEOUT_MS }),
            map((data) => ({ kind: 'ready', data }) as ResourceState<OptimalWindowResponse>),
            catchError(() =>
              of({ kind: 'error', message: 'The planner is temporarily unavailable.' } as ResourceState<OptimalWindowResponse>),
            ),
            startWith({ kind: 'connecting' } as ResourceState<OptimalWindowResponse>),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((state) => {
        this.plannerState = state;
        this.changeDetectorRef.markForCheck();
      });
  }

  private toDailyState(data: DailyEnergyResponse): ResourceState<DailyEnergyResponse> {
    if (data.days.length === 0 || data.days.every((day) => day.status === 'UNAVAILABLE')) {
      return { kind: 'empty', data };
    }
    const hasPartialCoverage = data.currentStatus !== 'COMPLETE'
      || data.days.some((day) => day.status !== 'COMPLETE');
    return hasPartialCoverage ? { kind: 'partial', data } : { kind: 'ready', data };
  }

  private londonDateKey(instant: string): string {
    const parts = new Intl.DateTimeFormat('en-GB', {
      timeZone: 'Europe/London', year: 'numeric', month: '2-digit', day: '2-digit',
    }).formatToParts(new Date(instant));
    const get = (type: Intl.DateTimeFormatPartTypes) => parts.find((part) => part.type === type)?.value ?? '';
    return `${get('year')}-${get('month')}-${get('day')}`;
  }

  private addCalendarDays(date: string, days: number): string {
    const [year, month, day] = date.split('-').map(Number);
    const next = new Date(Date.UTC(year, month - 1, day + days));
    return `${next.getUTCFullYear()}-${String(next.getUTCMonth() + 1).padStart(2, '0')}-${String(next.getUTCDate()).padStart(2, '0')}`;
  }
}
