import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { Charger } from '../../core/models/charging.model';
import { displayNameForRegion } from './dno-region-catalog';

@Component({
  selector: 'app-charger-details',
  standalone: true,
  imports: [CommonModule, RouterLink],
  templateUrl: './charger-details.component.html',
  styleUrl: './charger-details.component.css',
})
export class ChargerDetailsComponent {
  @Input({ required: true }) charger!: Charger;

  regionName(regionId: number): string {
    return displayNameForRegion(regionId);
  }

  connectorName(charger: Charger): string {
    return charger.connector === 'TYPE_2' ? 'Type 2' : 'CCS2';
  }
}
