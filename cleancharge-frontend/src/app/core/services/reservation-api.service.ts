import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, switchMap, throwError, timeout } from 'rxjs';

import {
  ChargerAvailability,
  CreateReservationRequest,
  Reservation,
  ReservationPage,
} from '../models/charging.model';
import { SessionService } from './session.service';

@Injectable({ providedIn: 'root' })
export class ReservationApiService {
  private readonly http = inject(HttpClient);
  private readonly session = inject(SessionService);

  getAvailability(chargerId: string, from: string, to: string): Observable<ChargerAvailability> {
    const params = new HttpParams().set('from', from).set('to', to);
    return this.http.get<ChargerAvailability>(`/api/v1/chargers/${encodeURIComponent(chargerId)}/availability`, { params });
  }

  getMyReservations(page = 0, size = 50): Observable<ReservationPage> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.privateRequest(() => this.http.get<ReservationPage>('/api/v1/reservations', { params }));
  }

  createReservation(request: CreateReservationRequest): Observable<Reservation> {
    return this.privateRequest(() => this.http.post<Reservation>('/api/v1/reservations', request).pipe(timeout({ first: 20_000 })));
  }

  cancelReservation(id: string): Observable<Reservation> {
    return this.privateRequest(() => this.http.post<Reservation>(`/api/v1/reservations/${encodeURIComponent(id)}/cancel`, null).pipe(timeout({ first: 20_000 })));
  }

  private privateRequest<T>(request: () => Observable<T>): Observable<T> {
    return this.session.ensureSession().pipe(
      switchMap(request),
      catchError((error: unknown) => {
        if (isHttpStatus(error, 401)) this.session.markExpired();
        return throwError(() => error);
      }),
    );
  }
}

export function isHttpStatus(error: unknown, status: number): boolean {
  return typeof error === 'object' && error !== null && 'status' in error
    && (error as { status?: unknown }).status === status;
}

export function isUncertainMutationOutcome(error: unknown): boolean {
  return error instanceof Error && error.name === 'TimeoutError' || isHttpStatus(error, 0);
}
