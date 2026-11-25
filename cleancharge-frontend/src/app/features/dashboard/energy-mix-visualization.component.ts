import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';

import { FuelShare } from '../../core/models/energy.model';
import { fuelColor, fuelLabel } from './fuel-colors';

@Component({
  selector: 'app-energy-mix-visualization',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './energy-mix-visualization.component.html',
  styleUrl: './energy-mix-visualization.component.css',
})
export class EnergyMixVisualizationComponent {
  @Input() shares: FuelShare[] = [];

  colorFor(fuel: string): string {
    return fuelColor(fuel);
  }

  labelFor(fuel: string): string {
    return fuelLabel(fuel);
  }

  get accessibleSummary(): string {
    return `Generation mix: ${this.shares
      .map((share) => `${fuelLabel(share.fuel)} ${share.percentage.toFixed(1)} percent`)
      .join(', ')}`;
  }
}
