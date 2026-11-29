import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';

import { DailyEnergyMixDay } from '../../core/models/energy.model';
import { EnergyMixVisualizationComponent } from './energy-mix-visualization.component';

@Component({
  selector: 'app-energy-day-card',
  standalone: true,
  imports: [CommonModule, EnergyMixVisualizationComponent],
  templateUrl: './energy-day-card.component.html',
  styleUrl: './energy-day-card.component.css',
})
export class EnergyDayCardComponent {
  @Input({ required: true }) date = '';
  @Input() regionName = 'Great Britain · National';
  @Input() day: DailyEnergyMixDay | null = null;

  get status(): string {
    return this.day?.status ?? 'UNAVAILABLE';
  }

  get statusLabel(): string {
    return this.status === 'COMPLETE' ? 'Complete' : this.status === 'PARTIAL' ? 'Partial' : 'Unavailable';
  }

  formatDate(date: string): string {
    const [year, month, day] = date.split('-').map(Number);
    if (!year || !month || !day) return date;
    return new Intl.DateTimeFormat('en-GB', { weekday: 'short', day: 'numeric', month: 'short', timeZone: 'UTC' })
      .format(new Date(Date.UTC(year, month - 1, day)));
  }
}
