import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, switchMap, throwError, timeout } from 'rxjs';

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
    return this.privateMutation(() => this.http.post<Reservation>('/api/v1/reservations', request).pipe(
      timeout({ first: 20_000 }), map((value) => {
        const reservation = validateMutationReservation(value);
        const expectedEnd = Date.parse(request.startAt) + request.durationHours * 60 * 60 * 1000;
        if (reservation.status !== 'CONFIRMED' || reservation.chargerId !== request.chargerId
            || Date.parse(reservation.startAt) !== Date.parse(request.startAt)
            || Date.parse(reservation.endAt) !== expectedEnd || reservation.durationHours !== request.durationHours) {
          throw new InvalidMutationResponseError();
        }
        return reservation;
      })));
  }

  cancelReservation(id: string): Observable<Reservation> {
    return this.privateMutation(() => this.http.post<Reservation>(`/api/v1/reservations/${encodeURIComponent(id)}/cancel`, null).pipe(
      timeout({ first: 20_000 }), map((value) => {
        const reservation = validateMutationReservation(value);
        if (reservation.id !== id || reservation.status !== 'CANCELLED') throw new InvalidMutationResponseError();
        return reservation;
      })));
  }

  deleteReservation(id: string): Observable<void> {
    return this.privateMutation(() => this.http.delete<void>(`/api/v1/reservations/${encodeURIComponent(id)}`).pipe(
      timeout({ first: 20_000 }),
    ));
  }

  private privateRequest<T>(request: () => Observable<T>): Observable<T> {
    return this.session.ensureSession().pipe(
      switchMap(() => this.authenticatedRequest(request)),
    );
  }

  private privateMutation<T>(request: () => Observable<T>): Observable<T> {
    return this.session.ensureSession().pipe(
      catchError((error: unknown) => throwError(() => new MutationNotSentError(error))),
      switchMap(() => this.authenticatedRequest(request)),
    );
  }

  private authenticatedRequest<T>(request: () => Observable<T>): Observable<T> {
    const expectedGeneration = this.session.generation;
    return request().pipe(catchError((error: unknown) => {
      if (isHttpStatus(error, 401)) this.session.markExpired(expectedGeneration);
      return throwError(() => error);
    }));
  }
}

/** A failed session bootstrap is known to have happened before the write was sent. */
export class MutationNotSentError extends Error {
  constructor(readonly originalError: unknown) {
    super('The reservation mutation was not sent because the booking session was unavailable.');
  }
}

export function isHttpStatus(error: unknown, status: number): boolean {
  if (error instanceof MutationNotSentError) return isHttpStatus(error.originalError, status);
  return typeof error === 'object' && error !== null && 'status' in error
    && (error as { status?: unknown }).status === status;
}

export function isUncertainMutationOutcome(error: unknown): boolean {
  if (error instanceof MutationNotSentError) return false;
  if (error instanceof Error && error.name === 'TimeoutError') return true;
  if (error instanceof Error && error.name === 'InvalidMutationResponseError') return true;
  if (typeof error === 'object' && error !== null && 'status' in error) {
    const status = (error as { status?: unknown }).status;
    return status === 0 || typeof status === 'number' && status >= 500 || status === 200 || status === 201 || status === 202 || status === 204;
  }
  return false;
}

function validateMutationReservation(value: unknown): Reservation {
  if (typeof value !== 'object' || value === null) throw new InvalidMutationResponseError();
  const reservation = value as Partial<Reservation>;
  const validDate = (candidate: unknown) => typeof candidate === 'string' && Number.isFinite(Date.parse(candidate));
  const startMillis = validDate(reservation.startAt) ? Date.parse(reservation.startAt!) : NaN;
  const endMillis = validDate(reservation.endAt) ? Date.parse(reservation.endAt!) : NaN;
  const cancelledAtValid = validDate(reservation.cancelledAt);
  if (typeof reservation.id !== 'string' || reservation.id.length === 0
      || typeof reservation.chargerId !== 'string' || typeof reservation.chargerName !== 'string' || reservation.chargerName.length === 0
      || !Number.isFinite(startMillis) || !Number.isFinite(endMillis) || endMillis <= startMillis || !validDate(reservation.createdAt)
      || !Number.isInteger(reservation.durationHours) || reservation.durationHours! < 1 || reservation.durationHours! > 6
      || endMillis - startMillis !== reservation.durationHours! * 60 * 60 * 1000
      || (reservation.status !== 'CONFIRMED' && reservation.status !== 'CANCELLED')
      || (reservation.status === 'CONFIRMED' && reservation.cancelledAt !== null)
      || (reservation.status === 'CANCELLED' && !cancelledAtValid)) {
    throw new InvalidMutationResponseError();
  }
  return reservation as Reservation;
}

class InvalidMutationResponseError extends Error {
  constructor() {
    super('The server returned a malformed reservation mutation response.');
    this.name = 'InvalidMutationResponseError';
  }
}
