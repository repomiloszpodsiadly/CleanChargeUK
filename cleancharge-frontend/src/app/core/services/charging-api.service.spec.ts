import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { Charger } from '../models/charging.model';
import { ChargingApiService } from './charging-api.service';

describe('ChargingApiService', () => {
  let service: ChargingApiService;
  let http: HttpTestingController;

  const chargers: Charger[] = [{
    id: 'demo-aberdeen-01', name: 'CleanCharge Demo Aberdeen 01', locality: 'Aberdeen', regionId: 1,
    latitude: 57.1497, longitude: -2.0943, powerKw: 50, connector: 'CCS2', chargingType: 'DC',
    source: 'DEMO', active: true,
  }];

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [HttpClientTestingModule], providers: [ChargingApiService] });
    service = TestBed.inject(ChargingApiService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('deduplicates an in-flight catalogue request and reuses the successful result', async () => {
    const first = firstValueFrom(service.getChargers());
    const second = firstValueFrom(service.getChargers());
    const request = http.expectOne('/api/v1/chargers');
    expect(request.request.method).toBe('GET');
    request.flush({ chargers });
    expect(await first).toEqual(chargers);
    expect(await second).toEqual(chargers);
    expect(await firstValueFrom(service.getChargers())).toEqual(chargers);
    http.expectNone('/api/v1/chargers');
  });

  it('caches a valid empty catalogue instead of inventing a fallback', async () => {
    const result = firstValueFrom(service.getChargers());
    http.expectOne('/api/v1/chargers').flush({ chargers: [] });
    expect(await result).toEqual([]);
    expect(await firstValueFrom(service.getChargers())).toEqual([]);
    http.expectNone('/api/v1/chargers');
  });

  it('does not cache failures and retries only after an explicit retry request', async () => {
    const failed = firstValueFrom(service.getChargers()).catch((error: unknown) => error);
    http.expectOne('/api/v1/chargers').flush('unavailable', { status: 503, statusText: 'Unavailable' });
    expect(await failed).toMatchObject({ status: 503 });

    const retry = firstValueFrom(service.retryChargers());
    http.expectOne('/api/v1/chargers').flush({ chargers });
    expect(await retry).toEqual(chargers);
  });
});
