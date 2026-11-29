import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable, finalize, map, of, shareReplay, tap } from 'rxjs';

import { Charger, ChargerCatalogResponse } from '../models/charging.model';

const CATALOG_FRESH_FOR_MS = 5 * 60 * 1000;

@Injectable({ providedIn: 'root' })
export class ChargingApiService {
  private readonly http = inject(HttpClient);
  private cached: readonly Charger[] | null = null;
  private cachedAt = 0;
  private inFlight$: Observable<readonly Charger[]> | null = null;

  getChargers(): Observable<readonly Charger[]> {
    if (this.inFlight$ !== null) return this.inFlight$;
    if (this.cached !== null && Date.now() - this.cachedAt < CATALOG_FRESH_FOR_MS) {
      return of(this.cached);
    }

    const request$ = this.http.get<ChargerCatalogResponse>('/api/v1/chargers').pipe(
      map((response) => {
        if (response === null || !Array.isArray(response.chargers)) {
          throw new Error('The charger catalogue response is invalid.');
        }
        return Object.freeze([...response.chargers]);
      }),
      tap((chargers) => {
        this.cached = chargers;
        this.cachedAt = Date.now();
      }),
      finalize(() => {
        if (this.inFlight$ === request$) this.inFlight$ = null;
      }),
      shareReplay({ bufferSize: 1, refCount: false }),
    );
    this.inFlight$ = request$;
    return request$;
  }

  retryChargers(): Observable<readonly Charger[]> {
    this.cached = null;
    this.cachedAt = 0;
    return this.getChargers();
  }
}
