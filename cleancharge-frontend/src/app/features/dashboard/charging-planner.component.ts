import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { RouterLink } from '@angular/router';

import { ForecastFreshness, OptimalWindowResponse, ResourceState } from '../../core/models/energy.model';
import { FORECAST_MAXIMUM_AGE_MS, FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';
import { formatLondonInstant, halfHourSnapshotEnd, parseLondonInstant } from '../../shared/london-time';

@Component({
  selector: 'app-charging-planner',
  standalone: true,
  imports: [CommonModule, RouterLink],
  templateUrl: './charging-planner.component.html',
  styleUrl: './charging-planner.component.css',
})
export class ChargingPlannerComponent {
  @Input({ required: true }) hours = 3;
  @Input({ required: true }) state: ResourceState<OptimalWindowResponse> = { kind: 'connecting' };
  @Input() regionId: number | null = null;
  @Input() regionName = 'Great Britain';
  @Input() now = Date.now();
  @Output() hoursChange = new EventEmitter<number>();
  @Output() retry = new EventEmitter<void>();

  get recommendationExpired(): boolean {
    if (this.state.kind !== 'ready' || this.state.data.status !== 'AVAILABLE') return false;
    const start = parseLondonInstant(this.state.data.start);
    const asOf = parseLondonInstant(this.state.data.asOf);
    return start === null || asOf === null || start < asOf || this.now >= start || this.generationSnapshotExpired;
  }

  get noWindowExpired(): boolean {
    if (this.state.kind !== 'ready' || this.state.data.status !== 'NO_WINDOW') return false;
    const snapshotEnd = halfHourSnapshotEnd(this.state.data.asOf);
    return snapshotEnd === null || this.now >= snapshotEnd || this.generationSnapshotExpired;
  }

  get canBookWindow(): boolean {
    if (this.state.kind !== 'ready') return false;
    const data = this.state.data;
    if (data.status !== 'AVAILABLE' || data.coverageStatus === 'UNAVAILABLE' || this.recommendationExpired
        || data.regionId !== this.regionId || data.hours !== this.hours
        || !Number.isInteger(data.hours) || data.hours < 1 || data.hours > 6
        || data.start === null || data.end === null) return false;
    const start = parseLondonInstant(data.start);
    const end = parseLondonInstant(data.end);
    return start !== null && end !== null && end - start === data.hours * 60 * 60 * 1000;
  }

  get handoffQueryParams(): Record<string, string | number> {
    if (!this.canBookWindow || this.state.kind !== 'ready') return {};
    const data = this.state.data;
    const params: Record<string, string | number> = {
      handoff: 'planner',
      windowStatus: data.status,
      startAt: new Date(parseLondonInstant(data.start!)!).toISOString(),
      durationHours: data.hours,
      coverageStatus: data.coverageStatus,
      freshness: data.freshness ?? 'UNKNOWN',
    };
    if (data.regionId !== null) params['regionId'] = data.regionId;
    return params;
  }

  get refreshRecommended(): boolean {
    if (this.state.kind !== 'ready') return false;
    const data = this.state.data;
    if (data.freshness === 'STALE') return true;
    return [data.generationProvenance?.fetchedAt, data.intensityProvenance?.fetchedAt]
      .some((value) => {
        if (value === undefined) return false;
        const fetchedAt = parseLondonInstant(value);
        return fetchedAt !== null && this.now - fetchedAt >= FORECAST_REFRESH_AFTER_MS;
      });
  }

  freshnessLabel(freshness: ForecastFreshness | null): string {
    if (freshness === 'STALE') return 'Stale at fetch';
    if (freshness === 'FRESH') return 'Fresh at fetch';
    return 'Freshness unavailable';
  }

  formatMetricAge(value: string | null): string {
    const fetchedAt = value === null ? null : parseLondonInstant(value);
    if (fetchedAt === null) return 'Age unavailable';
    const ageMinutes = Math.max(0, Math.floor((this.now - fetchedAt) / 60_000));
    if (ageMinutes === 0) return 'Fetched just now';
    if (ageMinutes < 60) return `Fetched ${ageMinutes} ${ageMinutes === 1 ? 'minute' : 'minutes'} ago`;
    const ageHours = Math.floor(ageMinutes / 60);
    const remainingMinutes = ageMinutes % 60;
    return `Fetched ${ageHours} ${ageHours === 1 ? 'hour' : 'hours'}${remainingMinutes === 0 ? '' : ` ${remainingMinutes} min`} ago`;
  }

  onHoursInput(event: Event): void {
    const hours = Number((event.target as HTMLInputElement).value);
    if (Number.isInteger(hours) && hours >= 1 && hours <= 6) this.hoursChange.emit(hours);
  }

  formatLondonInstant(value: string | null): string {
    return formatLondonInstant(value);
  }

  private get generationSnapshotExpired(): boolean {
    if (this.state.kind !== 'ready') return false;
    const generationFetchedAt = this.state.data.generationProvenance?.fetchedAt;
    if (generationFetchedAt === undefined) return true;
    const generationEpoch = parseLondonInstant(generationFetchedAt);
    if (generationEpoch === null || this.now - generationEpoch > FORECAST_MAXIMUM_AGE_MS) return true;

    const intensityFetchedAt = this.state.data.intensityProvenance?.fetchedAt;
    if (intensityFetchedAt === undefined) return false;
    const intensityEpoch = parseLondonInstant(intensityFetchedAt);
    return intensityEpoch === null || this.now - intensityEpoch > FORECAST_MAXIMUM_AGE_MS;
  }
}
