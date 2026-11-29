import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom, of, throwError } from 'rxjs';

import { Reservation } from '../models/charging.model';
import { ReservationApiService, isHttpStatus, isUncertainMutationOutcome } from './reservation-api.service';
import { SessionService } from './session.service';

describe('ReservationApiService', () => {
  let service: ReservationApiService;
  let http: HttpTestingController;
  const session = { ensureSession: vi.fn(() => of(undefined)), markExpired: vi.fn() };
  const reservation: Reservation = {
    id: 'reservation-1', chargerId: 'demo-london-01', chargerName: 'Demo London',
    startAt: '2030-01-01T14:15:00Z', endAt: '2030-01-01T16:15:00Z', durationHours: 2,
    status: 'CONFIRMED', createdAt: '2030-01-01T10:00:00Z', cancelledAt: null,
  };

  beforeEach(() => {
    session.ensureSession.mockClear();
    session.markExpired.mockClear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: SessionService, useValue: session }],
    });
    service = TestBed.inject(ReservationApiService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('requests actual public availability with offset-bearing bounds', async () => {
    const response = firstValueFrom(service.getAvailability('demo-london-01', '2030-01-01T00:00:00Z', '2030-01-02T00:00:00Z'));
    const request = http.expectOne('/api/v1/chargers/demo-london-01/availability?from=2030-01-01T00:00:00Z&to=2030-01-02T00:00:00Z');
    expect(request.request.method).toBe('GET');
    request.flush({ chargerId: 'demo-london-01', from: '2030-01-01T00:00:00Z', to: '2030-01-02T00:00:00Z', busy: [], asOf: '2030-01-01T10:00:00Z' });
    expect((await response).busy).toEqual([]);
    expect(session.ensureSession).not.toHaveBeenCalled();
  });

  it('loads only the current anonymous owner history after the session is ready', async () => {
    const response = firstValueFrom(service.getMyReservations(1, 50));
    const request = http.expectOne('/api/v1/reservations?page=1&size=50');
    expect(request.request.method).toBe('GET');
    expect(session.ensureSession).toHaveBeenCalledTimes(1);
    request.flush({ items: [reservation], page: 1, size: 50, totalElements: 51, totalPages: 2 });
    expect((await response).items).toEqual([reservation]);
  });

  it('sends one explicit create and one cancel mutation without replaying writes', async () => {
    const create = firstValueFrom(service.createReservation({
      chargerId: reservation.chargerId, startAt: reservation.startAt, durationHours: reservation.durationHours,
    }));
    const createRequest = http.expectOne('/api/v1/reservations');
    expect(createRequest.request.method).toBe('POST');
    expect(createRequest.request.body).toEqual({ chargerId: 'demo-london-01', startAt: reservation.startAt, durationHours: 2 });
    createRequest.flush(reservation, { status: 201, statusText: 'Created' });
    expect(await create).toEqual(reservation);

    const cancel = firstValueFrom(service.cancelReservation(reservation.id));
    const cancelRequest = http.expectOne(`/api/v1/reservations/${reservation.id}/cancel`);
    expect(cancelRequest.request.method).toBe('POST');
    cancelRequest.flush({ ...reservation, status: 'CANCELLED', cancelledAt: '2030-01-01T11:00:00Z' });
    expect((await cancel).status).toBe('CANCELLED');
    expect(session.ensureSession).toHaveBeenCalledTimes(2);
  });

  it('marks a 401 identity expiry and exposes timeout/network outcomes as uncertain', async () => {
    const failed = firstValueFrom(service.createReservation({
      chargerId: reservation.chargerId, startAt: reservation.startAt, durationHours: reservation.durationHours,
    })).catch((error: unknown) => error);
    http.expectOne('/api/v1/reservations').flush({}, { status: 401, statusText: 'Unauthorized' });
    expect(await failed).toMatchObject({ status: 401 });
    expect(session.markExpired).toHaveBeenCalledTimes(1);
    http.expectNone('/api/v1/reservations');

    expect(isHttpStatus({ status: 409 }, 409)).toBe(true);
    expect(isUncertainMutationOutcome({ status: 0 })).toBe(true);
    for (const status of [502, 503, 504]) expect(isUncertainMutationOutcome({ status })).toBe(true);
    expect(isUncertainMutationOutcome({ status: 409 })).toBe(false);
    const timeoutError = new Error('Timed out');
    timeoutError.name = 'TimeoutError';
    expect(isUncertainMutationOutcome(timeoutError)).toBe(true);
  });

  it('treats malformed successes as uncertain but a failed session bootstrap as not sent', async () => {
    const malformed = firstValueFrom(service.createReservation({
      chargerId: reservation.chargerId, startAt: reservation.startAt, durationHours: reservation.durationHours,
    })).catch((error: unknown) => error);
    http.expectOne('/api/v1/reservations').flush({}, { status: 201, statusText: 'Created' });
    expect(isUncertainMutationOutcome(await malformed)).toBe(true);

    session.ensureSession.mockReturnValueOnce(throwError(() => ({ status: 503 })));
    const notSent = firstValueFrom(service.createReservation({
      chargerId: reservation.chargerId, startAt: reservation.startAt, durationHours: reservation.durationHours,
    })).catch((error: unknown) => error);
    const error = await notSent;
    expect(isUncertainMutationOutcome(error)).toBe(false);
    expect(isHttpStatus(error, 503)).toBe(true);
    http.expectNone('/api/v1/reservations');
  });
});
