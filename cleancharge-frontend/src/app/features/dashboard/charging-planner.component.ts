import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';

import { OptimalWindowResponse, ResourceState } from '../../core/models/energy.model';
import { formatLondonInstant } from '../../shared/london-time';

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
  @Input() now = Date.now();
  @Output() hoursChange = new EventEmitter<number>();
  @Output() retry = new EventEmitter<void>();

  get recommendationExpired(): boolean {
    if (this.state.kind !== 'ready' || this.state.data.status !== 'AVAILABLE') return false;
    const start = Date.parse(this.state.data.start ?? '');
    const asOf = Date.parse(this.state.data.asOf);
    return !Number.isFinite(start) || !Number.isFinite(asOf) || start <= this.now || start <= asOf;
  }

  onHoursInput(event: Event): void {
    const hours = Number((event.target as HTMLInputElement).value);
    if (Number.isInteger(hours) && hours >= 1 && hours <= 6) this.hoursChange.emit(hours);
  }

  formatLondonInstant(value: string | null): string {
    return formatLondonInstant(value);
  }
}
