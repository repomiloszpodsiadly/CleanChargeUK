import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';

import { Charger } from '../../core/models/charging.model';
import { ChargerDetailsComponent } from './charger-details.component';
import { DNO_REGIONS, displayNameForRegion } from './dno-region-catalog';

@Component({
  selector: 'app-charger-discovery',
  standalone: true,
  imports: [CommonModule, ChargerDetailsComponent],
  templateUrl: './charger-discovery.component.html',
  styleUrl: './charger-discovery.component.css',
})
export class ChargerDiscoveryComponent {
  @Input() expanded = false;
  @Input() chargerState: 'loading' | 'ready' | 'error' = 'loading';
  @Input() chargers: readonly Charger[] = [];
  @Input() filteredChargers: readonly Charger[] = [];
  @Input() selectedChargerId: string | null = null;
  @Input() chargerMapError: string | null = null;
  @Input() searchQuery = '';
  @Input() regionFilter = 'all';
  @Input() powerFilter = 'all';
  @Input() connectorFilter = 'all';

  @Output() chargerSelected = new EventEmitter<string>();
  @Output() retry = new EventEmitter<void>();
  @Output() searchChange = new EventEmitter<string>();
  @Output() regionChange = new EventEmitter<string>();
  @Output() powerChange = new EventEmitter<string>();
  @Output() connectorChange = new EventEmitter<string>();

  readonly regions = DNO_REGIONS;

  get selectedCharger(): Charger | null {
    return this.chargers.find((charger) => charger.id === this.selectedChargerId) ?? null;
  }

  get powerOptions(): readonly number[] {
    return [...new Set(this.chargers.map((charger) => charger.powerKw))].sort((left, right) => left - right);
  }

  chargerRegionName(regionId: number): string {
    return displayNameForRegion(regionId);
  }

  connectorDisplayName(charger: Charger): string {
    return charger.connector === 'TYPE_2' ? 'Type 2' : 'CCS2';
  }

  emitValue(event: Event, output: EventEmitter<string>): void {
    output.emit((event.target as HTMLInputElement | HTMLSelectElement).value);
  }
}
