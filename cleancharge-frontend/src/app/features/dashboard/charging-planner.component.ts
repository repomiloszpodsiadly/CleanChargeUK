import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { RouterLink } from '@angular/router';

import { OptimalWindowResponse, ResourceState } from '../../core/models/energy.model';
import { FORECAST_MAXIMUM_AGE_MS } from '../../shared/forecast-freshness';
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
