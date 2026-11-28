import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import {
  DailyEnergyResponse,
  EnergyForecastResponse,
  EnergyRegion,
  OptimalWindowResponse,
  RegionalEnergyForecastBatch,
} from '../models/energy.model';

@Injectable({ providedIn: 'root' })
export class EnergyApiService {
  private readonly http = inject(HttpClient);

  getRegions(): Observable<EnergyRegion[]> {
    return this.http.get<EnergyRegion[]>('/api/v1/energy/regions');
  }

  getDaily(regionId: number | null): Observable<DailyEnergyResponse> {
    const params = regionId === null ? new HttpParams() : new HttpParams().set('regionId', regionId);
    return this.http.get<DailyEnergyResponse>('/api/v1/energy/daily', { params });
  }

  getForecast(regionId: number | null): Observable<EnergyForecastResponse> {
    const params = regionId === null ? new HttpParams() : new HttpParams().set('regionId', regionId);
    return this.http.get<EnergyForecastResponse>('/api/v1/energy/forecast', { params });
  }

  getRegionalForecastBatch(): Observable<RegionalEnergyForecastBatch> {
    return this.http.get<RegionalEnergyForecastBatch>('/api/v1/energy/regions/forecast');
  }

  getOptimalWindow(hours: number, regionId: number | null): Observable<OptimalWindowResponse> {
    let params = new HttpParams().set('hours', hours);
    if (regionId !== null) params = params.set('regionId', regionId);
    return this.http.get<OptimalWindowResponse>('/api/v1/planner/optimal-window', { params });
  }
}
