import { provideHttpClient, withXsrfConfiguration } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom, of, throwError } from 'rxjs';

import { Reservation } from '../models/charging.model';
import { MutationNotSentError, ReservationApiService, isHttpStatus, isUncertainMutationOutcome } from './reservation-api.service';
import { SessionService } from './session.service';

describe('ReservationApiService', () => {
  let service: ReservationApiService;
  let http: HttpTestingController;
  const session = { generation: 1, ensureSession: vi.fn(() => of(undefined)), markExpired: vi.fn() };
  const reservation: Reservation = {
    id: 'reservation-1', chargerId: 'demo-london-01', chargerName: 'Demo London',
    startAt: '2030-01-01T14:15:00Z', endAt: '2030-01-01T16:15:00Z', durationHours: 2,
    createdAt: '2030-01-01T10:00:00Z',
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

  it('sends one explicit create mutation without replaying writes', async () => {
    const create = firstValueFrom(service.createReservation({
      chargerId: reservation.chargerId, startAt: reservation.startAt, durationHours: reservation.durationHours,
    }));
    const createRequest = http.expectOne('/api/v1/reservations');
    expect(createRequest.request.method).toBe('POST');
    expect(createRequest.request.body).toEqual({ chargerId: 'demo-london-01', startAt: reservation.startAt, durationHours: 2 });
    createRequest.flush(reservation, { status: 201, statusText: 'Created' });
    expect(await create).toEqual(reservation);

    expect(session.ensureSession).toHaveBeenCalledTimes(1);
  });

  it('accepts only an empty 204 response for DELETE', async () => {
    const deleted = firstValueFrom(service.deleteReservation(reservation.id));
    const request = http.expectOne(`/api/v1/reservations/${reservation.id}`);
    expect(request.request.method).toBe('DELETE');
    request.flush(null, { status: 204, statusText: 'No Content' });
    expect(await deleted).toBeUndefined();

    for (const status of [200, 201, 202]) {
      const failed = firstValueFrom(service.deleteReservation(reservation.id))
        .catch((error: unknown) => error);
      const unexpected = http.expectOne(`/api/v1/reservations/${reservation.id}`);
      unexpected.flush({}, { status, statusText: 'Unexpected success' });
      expect(isUncertainMutationOutcome(await failed)).toBe(true);
      http.expectNone(`/api/v1/reservations/${reservation.id}`);
    }
  });

  it('treats DELETE network, timeout and server failures as uncertain without replay', async () => {
    const networkFailure = firstValueFrom(service.deleteReservation(reservation.id))
      .catch((error: unknown) => error);
    http.expectOne(`/api/v1/reservations/${reservation.id}`)
      .error(new ProgressEvent('error'));
    expect(isUncertainMutationOutcome(await networkFailure)).toBe(true);
    http.expectNone(`/api/v1/reservations/${reservation.id}`);

    vi.useFakeTimers();
    try {
      const timedOut = firstValueFrom(service.deleteReservation(reservation.id))
        .catch((error: unknown) => error);
      http.expectOne(`/api/v1/reservations/${reservation.id}`);
      await vi.advanceTimersByTimeAsync(20_001);
      expect(isUncertainMutationOutcome(await timedOut)).toBe(true);
      http.expectNone(`/api/v1/reservations/${reservation.id}`);
    } finally {
      vi.useRealTimers();
    }

    const serverFailure = firstValueFrom(service.deleteReservation(reservation.id))
      .catch((error: unknown) => error);
    http.expectOne(`/api/v1/reservations/${reservation.id}`)
      .flush({ status: 503 }, { status: 503, statusText: 'Unavailable' });
    expect(isUncertainMutationOutcome(await serverFailure)).toBe(true);
    http.expectNone(`/api/v1/reservations/${reservation.id}`);
  });

  it('marks a 401 identity expiry and exposes timeout/network outcomes as uncertain', async () => {
    const failed = firstValueFrom(service.createReservation({
      chargerId: reservation.chargerId, startAt: reservation.startAt, durationHours: reservation.durationHours,
    })).catch((error: unknown) => error);
    http.expectOne('/api/v1/reservations').flush({}, { status: 401, statusText: 'Unauthorized' });
    expect(await failed).toMatchObject({ status: 401 });
    expect(session.markExpired).toHaveBeenCalledWith(1);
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

describe('ReservationApiService with the actual SessionService', () => {
  let service: ReservationApiService;
  let session: SessionService;
  let http: HttpTestingController;

  const requestBody = {
    chargerId: 'demo-london-01', startAt: '2030-01-01T14:15:00Z', durationHours: 2,
  };

  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=csrf-fixture; path=/';
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' })),
        provideHttpClientTesting(),
      ],
    });
    service = TestBed.inject(ReservationApiService);
    session = TestBed.inject(SessionService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    document.cookie = 'XSRF-TOKEN=; Max-Age=0; path=/';
  });

  async function establishSession(): Promise<number> {
    const ready = firstValueFrom(session.bootstrap());
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/v1/session').flush({ expiresAt: '2030-01-31T12:00:00Z' });
    await ready;
    return session.generation;
  }

  async function expireAndReplace(generation: number): Promise<number> {
    // The current-generation expiration is performed by an authenticated request below.
    const failure = firstValueFrom(service.getMyReservations()).catch((error: unknown) => error);
    const request = http.expectOne('/api/v1/reservations?page=0&size=50');
    request.flush({}, { status: 401, statusText: 'Unauthorized' });
    await failure;
    expect(session.state).toBe('expired');
    expect(session.generation).toBe(generation + 1);

    const recovered = firstValueFrom(session.recoverExpiredSession());
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/v1/session').flush({ expiresAt: '2030-02-01T12:00:00Z' });
    await recovered;
    return session.generation;
  }

  it('T01 expires the current generation when its authenticated request receives 401', async () => {
    const generation = await establishSession();
    const failed = firstValueFrom(service.getMyReservations()).catch((error: unknown) => error);
    http.expectOne('/api/v1/reservations?page=0&size=50')
      .flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(await failed).toMatchObject({ status: 401 });
    expect(session.state).toBe('expired');
    expect(session.generation).toBe(generation + 1);
  });

  it('T02 ignores a delayed generation A 401 after generation B is ready', async () => {
    const generationA = await establishSession();
    const delayed = firstValueFrom(service.getMyReservations()).catch((error: unknown) => error);
    const delayedRequest = http.expectOne('/api/v1/reservations?page=0&size=50');
    const generationB = await expireAndReplace(generationA);

    delayedRequest.flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(await delayed).toMatchObject({ status: 401 });
    expect(session.state).toBe('ready');
    expect(session.generation).toBe(generationB);
  });

  it('T03 ignores a delayed create 401 from generation A after generation B is ready', async () => {
    const generationA = await establishSession();
    const delayed = firstValueFrom(service.createReservation(requestBody)).catch((error: unknown) => error);
    const delayedRequest = http.expectOne('/api/v1/reservations');
    expect(delayedRequest.request.method).toBe('POST');
    const generationB = await expireAndReplace(generationA);

    delayedRequest.flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(await delayed).toMatchObject({ status: 401 });
    expect(session.state).toBe('ready');
    expect(session.generation).toBe(generationB);
    http.expectNone('/api/v1/reservations');
  });

  it('T04 expires the active session when DELETE receives 401', async () => {
    const generation = await establishSession();
    const failed = firstValueFrom(service.deleteReservation('reservation-delete-401'))
      .catch((error: unknown) => error);
    const request = http.expectOne('/api/v1/reservations/reservation-delete-401');
    expect(request.request.method).toBe('DELETE');
    request.flush(null, { status: 401, statusText: 'Unauthorized' });

    expect(await failed).toMatchObject({ status: 401 });
    expect(session.state).toBe('expired');
    expect(session.generation).toBe(generation + 1);
  });

  it('T05 keeps a replacement identity ready after a delayed private-history 401', async () => {
    const generationA = await establishSession();
    const delayed = firstValueFrom(service.getMyReservations(1, 50)).catch((error: unknown) => error);
    const delayedRequest = http.expectOne('/api/v1/reservations?page=1&size=50');
    const generationB = await expireAndReplace(generationA);

    delayedRequest.flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(await delayed).toMatchObject({ status: 401 });
    expect(session.state).toBe('ready');
    expect(session.generation).toBe(generationB);
  });

  it('T06 captures the generation only after session bootstrap and dispatches once', async () => {
    const expired = vi.spyOn(session, 'markExpired');
    const failed = firstValueFrom(service.createReservation(requestBody)).catch((error: unknown) => error);
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    const bootstrap = http.expectOne('/api/v1/session');
    expect(bootstrap.request.method).toBe('POST');
    bootstrap.flush({ expiresAt: '2030-01-31T12:00:00Z' });
    const dispatchedGeneration = session.generation;
    const request = http.expectOne('/api/v1/reservations');
    expect(request.request.method).toBe('POST');
    request.flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(await failed).toMatchObject({ status: 401 });
    expect(expired).toHaveBeenCalledWith(dispatchedGeneration);
    expect(session.state).toBe('expired');
    http.expectNone('/api/v1/reservations');
  });

  it('T07 does not dispatch a reservation mutation when bootstrap fails', async () => {
    const failed = firstValueFrom(service.createReservation(requestBody)).catch((error: unknown) => error);
    http.expectOne('/api/v1/session/csrf').flush('unavailable', { status: 503, statusText: 'Unavailable' });

    expect(await failed).toBeInstanceOf(MutationNotSentError);
    expect(session.state).toBe('error');
    http.expectNone('/api/v1/session');
    http.expectNone('/api/v1/reservations');
  });

  it('T08 keeps network and server failures uncertain after exactly one dispatched write', async () => {
    await establishSession();
    const failed = firstValueFrom(service.createReservation(requestBody)).catch((error: unknown) => error);
    const request = http.expectOne('/api/v1/reservations');
    request.flush({}, { status: 503, statusText: 'Unavailable' });

    expect(isUncertainMutationOutcome(await failed)).toBe(true);
    http.expectNone('/api/v1/reservations');
  });

  it('T09 does not replay a failed POST', async () => {
    await establishSession();
    const failed = firstValueFrom(service.createReservation(requestBody)).catch((error: unknown) => error);
    const request = http.expectOne('/api/v1/reservations');
    request.flush({}, { status: 502, statusText: 'Bad Gateway' });

    expect(await failed).toMatchObject({ status: 502 });
    http.expectNone('/api/v1/reservations');
  });
});
