import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { firstValueFrom } from 'rxjs';

import { EnergyApiService } from './energy-api.service';
import {
  DailyEnergyResponse,
  EnergyForecastResponse,
  EnergyRegion,
  OptimalWindowResponse,
  RegionalEnergyForecastBatch,
} from '../models/energy.model';

describe('EnergyApiService', () => {
  let service: EnergyApiService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [HttpClientTestingModule], providers: [EnergyApiService] });
    service = TestBed.inject(EnergyApiService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('loads the canonical supported region catalog', async () => {
    const regions: EnergyRegion[] = [{ id: 13, name: 'London' }];
    const response = firstValueFrom(service.getRegions());
    const request = http.expectOne('/api/v1/energy/regions');
    expect(request.request.method).toBe('GET');
    request.flush(regions);
    expect(await response).toEqual(regions);
  });

  it('requests national daily data without adding a region parameter', async () => {
    const response = firstValueFrom(service.getDaily(null));
    const request = http.expectOne('/api/v1/energy/daily');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.has('regionId')).toBe(false);
    request.flush({} as DailyEnergyResponse);
    await response;
  });

  it('requests one national forecast timeline without a region parameter', async () => {
    const response = firstValueFrom(service.getForecast(null));
    const request = http.expectOne('/api/v1/energy/forecast');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.has('regionId')).toBe(false);
    request.flush({} as EnergyForecastResponse);
    await response;
  });

  it('requests the complete regional forecast batch with one same-origin call', async () => {
    const response = firstValueFrom(service.getRegionalForecastBatch());
    const request = http.expectOne('/api/v1/energy/regions/forecast');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({} as RegionalEnergyForecastBatch);
    await response;
  });

  it('passes a selected DNO region ID to daily and planner contracts', async () => {
    const daily = firstValueFrom(service.getDaily(13));
    const forecast = firstValueFrom(service.getForecast(13));
    const planner = firstValueFrom(service.getOptimalWindow(5, 13));
    const dailyRequest = http.expectOne('/api/v1/energy/daily?regionId=13');
    const forecastRequest = http.expectOne('/api/v1/energy/forecast?regionId=13');
    const plannerRequest = http.expectOne('/api/v1/planner/optimal-window?hours=5&regionId=13');
    expect(dailyRequest.request.method).toBe('GET');
    expect(forecastRequest.request.method).toBe('GET');
    expect(plannerRequest.request.method).toBe('GET');
    dailyRequest.flush({} as DailyEnergyResponse);
    forecastRequest.flush({} as EnergyForecastResponse);
    plannerRequest.flush({} as OptimalWindowResponse);
    await Promise.all([daily, forecast, planner]);
  });
});
