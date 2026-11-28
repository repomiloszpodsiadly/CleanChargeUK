import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { Router, RouterLink } from '@angular/router';

import { RegionalEnergyExperienceComponent } from './regional-energy-experience.component';

@Component({
  selector: 'app-explore',
  standalone: true,
  imports: [CommonModule, RouterLink, RegionalEnergyExperienceComponent],
  templateUrl: './explore.component.html',
  styleUrl: './explore.component.css',
})
export class ExploreComponent {
  private readonly router = inject(Router);

  planInRegion(regionId: number): void {
    void this.router.navigate(['/'], { queryParams: { regionId } });
  }
}
