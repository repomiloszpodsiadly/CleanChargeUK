import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';

import { OptimalWindowResponse, ResourceState } from '../../core/models/energy.model';

@Component({
  selector: 'app-charging-planner',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './charging-planner.component.html',
  styleUrl: './charging-planner.component.css',
})
export class ChargingPlannerComponent {
  @Input({ required: true }) hours = 3;
  @Input({ required: true }) state: ResourceState<OptimalWindowResponse> = { kind: 'connecting' };
  @Input() regionName = 'Great Britain';
  @Output() hoursChange = new EventEmitter<number>();
  @Output() retry = new EventEmitter<void>();

  onHoursInput(event: Event): void {
    const hours = Number((event.target as HTMLInputElement).value);
    if (Number.isInteger(hours) && hours >= 1 && hours <= 6) this.hoursChange.emit(hours);
  }

  formatLondonInstant(value: string | null): string {
    if (value === null) return '';
    const instant = new Date(value);
    if (Number.isNaN(instant.getTime())) return '';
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
}
