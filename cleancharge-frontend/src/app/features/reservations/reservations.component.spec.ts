import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { BehaviorSubject, Subject, of, throwError } from 'rxjs';

import { Charger, ChargerAvailability, Reservation, ReservationPage } from '../../core/models/charging.model';
import { ChargingApiService } from '../../core/services/charging-api.service';
import { ReservationApiService } from '../../core/services/reservation-api.service';
import { SessionService, SessionState } from '../../core/services/session.service';
import { londonDateBounds } from '../../shared/london-time';
import { ReservationsComponent } from './reservations.component';

describe('ReservationsComponent', () => {
  let fixture: ComponentFixture<ReservationsComponent>;
  let routeParams: BehaviorSubject<ReturnType<typeof convertToParamMap>>;
  let sessionState: BehaviorSubject<SessionState>;
  let chargingApi: { getChargers: ReturnType<typeof vi.fn>; retryChargers: ReturnType<typeof vi.fn> };
  let reservationApi: {
    getAvailability: ReturnType<typeof vi.fn>;
    getMyReservations: ReturnType<typeof vi.fn>;
    createReservation: ReturnType<typeof vi.fn>;
    cancelReservation: ReturnType<typeof vi.fn>;
  };

  const london: Charger = {
    id: 'demo-london-01', name: 'Demo London Station', locality: 'London', regionId: 13,
    latitude: 51.5072, longitude: -0.1276, powerKw: 150, connector: 'CCS2', chargingType: 'DC', source: 'DEMO', active: true,
  };
  const edinburgh: Charger = {
    id: 'demo-edinburgh-01', name: 'Demo Edinburgh Station', locality: 'Edinburgh', regionId: 2,
    latitude: 55.9533, longitude: -3.1883, powerKw: 22, connector: 'TYPE_2', chargingType: 'AC', source: 'DEMO', active: true,
  };
  const confirmed: Reservation = {
    id: 'reservation-2030-1', chargerId: london.id, chargerName: london.name,
    startAt: '2030-01-01T14:15:00Z', endAt: '2030-01-01T16:15:00Z', durationHours: 2,
    status: 'CONFIRMED', createdAt: '2030-01-01T10:00:00Z', cancelledAt: null,
  };

  const page = (items: Reservation[] = []): ReservationPage => ({ items, page: 0, size: 50, totalElements: items.length, totalPages: items.length > 0 ? 1 : 0 });
  const availability = (chargerId: string, from: string, to: string, busy: ChargerAvailability['busy'] = []): ChargerAvailability => ({
    chargerId, from, to, busy, asOf: '2030-01-01T10:00:00Z',
  });
  const eventWithValue = (value: string): Event => ({ target: { value } }) as unknown as Event;

  beforeEach(async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2030-01-01T10:00:00Z'));
    routeParams = new BehaviorSubject(convertToParamMap({}));
    sessionState = new BehaviorSubject<SessionState>('ready');
    chargingApi = {
      getChargers: vi.fn(() => of([london, edinburgh])),
      retryChargers: vi.fn(() => of([london, edinburgh])),
    };
    reservationApi = {
      getAvailability: vi.fn((chargerId: string, from: string, to: string) => of(availability(chargerId, from, to))),
      getMyReservations: vi.fn(() => of(page())),
      createReservation: vi.fn(() => of(confirmed)),
      cancelReservation: vi.fn(() => of({ ...confirmed, status: 'CANCELLED', cancelledAt: '2030-01-01T11:00:00Z' })),
    };
    await TestBed.configureTestingModule({
      imports: [ReservationsComponent],
      providers: [
        { provide: ActivatedRoute, useValue: { queryParamMap: routeParams.asObservable() } },
        { provide: ChargingApiService, useValue: chargingApi },
        { provide: ReservationApiService, useValue: reservationApi },
        { provide: SessionService, useValue: {
          state$: sessionState.asObservable(),
          get state() { return sessionState.value; },
          bootstrap: vi.fn(() => of(undefined)),
          retryBootstrap: vi.fn(() => of(undefined)),
          recoverExpiredSession: vi.fn(() => of(undefined)),
        } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(ReservationsComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture.destroy();
    vi.useRealTimers();
  });

  it('uses London local day boundaries and renders repeated and missing half-hours correctly', () => {
    const component = fixture.componentInstance;
    component.onDateInput(eventWithValue('2025-03-30'));
    fixture.detectChanges();
    expect(reservationApi.getAvailability).toHaveBeenLastCalledWith(london.id, '2025-03-30T00:00:00.000Z', '2025-03-30T23:00:00.000Z');
    expect(component.calendarSlots).toHaveLength(46);
    expect(component.calendarSlots.map((slot) => slot.label)).not.toContain('01:30 BST');

    component.onDateInput(eventWithValue('2025-10-26'));
    fixture.detectChanges();
    expect(londonDateBounds('2025-10-26')?.elapsedHours).toBe(25);
    expect(component.calendarSlots).toHaveLength(50);
    expect(component.calendarSlots.filter((slot) => slot.label.startsWith('01:30'))
      .map((slot) => slot.label)).toEqual(['01:30 BST', '01:30 GMT']);
  });

  it('accepts arbitrary-minute starts and forces a choice for ambiguous times while rejecting spring gaps', () => {
    vi.setSystemTime(new Date('2025-03-01T12:00:00Z'));
    const component = fixture.componentInstance;
    component.onDateInput(eventWithValue('2025-03-30'));
    component.onStartTimeInput(eventWithValue('01:30'));
    expect(component.selectedStartAt).toBeNull();
    expect(component.startError).toContain('does not exist');

    component.onDateInput(eventWithValue('2030-01-01'));
    component.onStartTimeInput(eventWithValue('14:15'));
    expect(component.selectedStartAt).toBe('2030-01-01T14:15:00.000Z');
    expect(component.selectedEndAt).toBe('2030-01-01T15:15:00.000Z');
    expect(component.candidateState).toBe('free');

    component.onDateInput(eventWithValue('2025-10-26'));
    component.onStartTimeInput(eventWithValue('01:30'));
    expect(component.ambiguousCandidates.map((candidate) => candidate.offsetLabel)).toEqual(['BST', 'GMT']);
    expect(component.selectedStartAt).toBeNull();
    component.chooseWallTimeCandidate(component.ambiguousCandidates[1]);
    expect(component.selectedStartAt).toBe('2025-10-26T01:30:00.000Z');
  });

  it('does not treat an availability error or a partial range as free', () => {
    const component = fixture.componentInstance;
    reservationApi.getAvailability.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 503, statusText: 'Unavailable' })));
    component.onDateInput(eventWithValue('2030-01-02'));
    component.onStartTimeInput(eventWithValue('14:15'));
    fixture.detectChanges();
    expect(component.availabilityState).toBe('error');
    expect(component.candidateState).toBe('unknown');
    expect(component.canCreate).toBe(false);

    reservationApi.getAvailability.mockReturnValue(of(availability(london.id, '2030-01-02T00:00:00.000Z', '2030-01-02T14:30:00.000Z')));
    component.retryAvailability();
    expect(component.availabilityState).toBe('ready');
    expect(component.candidateState).toBe('unknown');
  });

  it('clips busy intervals at the day boundary and distinguishes only matching own reservations', () => {
    reservationApi.getMyReservations.mockReturnValue(of(page([confirmed])));
    fixture.componentInstance.retryHistory();
    reservationApi.getAvailability.mockReturnValue(of(availability(london.id, '2030-01-01T00:00:00Z', '2030-01-02T00:00:00Z', [
      { startAt: '2029-12-31T23:30:00Z', endAt: '2030-01-01T01:00:00Z' },
      { startAt: confirmed.startAt, endAt: confirmed.endAt },
      { startAt: '2030-01-01T17:00:00Z', endAt: '2030-01-01T18:00:00Z' },
    ])));
    fixture.componentInstance.retryAvailability();
    const slots = fixture.componentInstance.calendarSlots;
    expect(slots[0].instant).toBe('2030-01-01T00:00:00.000Z');
    expect(slots[0].state).toBe('busy');
    expect(slots.find((slot) => slot.instant === '2030-01-01T14:00:00.000Z')?.state).toBe('busy');
    expect(fixture.componentInstance.isOwnBusySlot('2030-01-01T14:00:00.000Z')).toBe(true);
    expect(fixture.componentInstance.isOwnBusySlot('2030-01-01T17:00:00.000Z')).toBe(false);

    fixture.componentInstance.historyState = 'error';
    expect(fixture.componentInstance.isOwnBusySlot('2030-01-01T14:00:00.000Z')).toBe(false);
    expect(fixture.componentInstance.calendarSlots.find((slot) => slot.instant === '2030-01-01T14:00:00.000Z')?.state).toBe('busy');
  });

  it('extends availability coverage when a selected duration crosses London midnight', () => {
    const component = fixture.componentInstance;
    const initialRequests = reservationApi.getAvailability.mock.calls.length;
    component.selectDuration(eventWithValue('2'));
    component.onStartTimeInput(eventWithValue('23:30'));
    expect(reservationApi.getAvailability.mock.calls.length).toBe(initialRequests + 1);
    expect(reservationApi.getAvailability).toHaveBeenLastCalledWith(
      london.id, '2030-01-01T00:00:00.000Z', '2030-01-02T01:30:00.000Z',
    );
    expect(component.selectedEndAt).toBe('2030-01-02T01:30:00.000Z');
    expect(component.candidateState).toBe('free');
  });

  it('locks the exact submitted snapshot and ignores a duplicate submit until the server answers', () => {
    const pending = new Subject<Reservation>();
    reservationApi.createReservation.mockReturnValue(pending.asObservable());
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    component.createReservation();
    component.createReservation();
    component.onStartTimeInput(eventWithValue('15:15'));
    expect(reservationApi.createReservation).toHaveBeenCalledTimes(1);
    expect(reservationApi.createReservation).toHaveBeenCalledWith({
      chargerId: london.id, startAt: '2030-01-01T14:15:00.000Z', durationHours: 1,
    });
    expect(component.selectedStartAt).toBe('2030-01-01T14:15:00.000Z');
    expect(component.createPending).toBe(true);

    pending.next({ ...confirmed, durationHours: 1, endAt: '2030-01-01T15:15:00Z' });
    pending.complete();
    expect(component.createPending).toBe(false);
    expect(component.createMessageKind).toBe('success');
    expect(component.historyItems[0].endAt).toBe('2030-01-01T15:15:00Z');
  });

  it('shows explicit session, CSRF, cap, and dependency errors without repeating the POST', () => {
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    const failures = [
      { status: 401, statusText: 'Unauthorized', expected: 'session expired' },
      { status: 403, statusText: 'Forbidden', expected: 'could not be verified' },
      { status: 429, statusText: 'Too Many Requests', expected: 'reservation limit' },
    ];
    for (const failure of failures) {
      reservationApi.createReservation.mockReturnValueOnce(throwError(() => new HttpErrorResponse(failure)));
      component.createReservation();
      expect(component.createMessage?.toLowerCase()).toContain(failure.expected);
      expect(component.createPending).toBe(false);
    }
    expect(reservationApi.createReservation).toHaveBeenCalledTimes(3);
  });

  it('ignores an older availability response after charger or date selection changes', () => {
    const pending: Subject<ChargerAvailability>[] = [];
    reservationApi.getAvailability.mockImplementation(() => {
      const response = new Subject<ChargerAvailability>();
      pending.push(response);
      return response.asObservable();
    });
    fixture.componentInstance.selectCharger(eventWithValue(edinburgh.id));
    fixture.componentInstance.onDateInput(eventWithValue('2030-01-02'));
    expect(pending).toHaveLength(2);
    pending[0].next(availability(edinburgh.id, '2030-01-01T00:00:00Z', '2030-01-02T00:00:00Z'));
    expect(fixture.componentInstance.availability).toBeNull();
    pending[1].next(availability(edinburgh.id, '2030-01-02T00:00:00Z', '2030-01-03T00:00:00Z'));
    expect(fixture.componentInstance.availability?.chargerId).toBe(edinburgh.id);
    expect(fixture.componentInstance.availability?.from).toBe('2030-01-02T00:00:00Z');
    expect(fixture.componentInstance.availabilityState).toBe('ready');
  });

  it('retains submitted selection after a conflict and refreshes public availability', () => {
    const component = fixture.componentInstance;
    component.onDateInput(eventWithValue('2030-01-01'));
    component.onStartTimeInput(eventWithValue('14:15'));
    reservationApi.createReservation.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 409, statusText: 'Conflict' })));
    component.createReservation();
    expect(component.selectedStartAt).toBe('2030-01-01T14:15:00.000Z');
    expect(component.createPending).toBe(false);
    expect(component.createMessage).toContain('just taken');
    expect(reservationApi.createReservation).toHaveBeenCalledTimes(1);
    expect(reservationApi.getAvailability).toHaveBeenCalledTimes(3);
  });

  it('keeps a timeout result unknown and blocks a new write until explicit acknowledgement', () => {
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    reservationApi.createReservation.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 0, statusText: 'Network Error' })));
    component.createReservation();
    expect(reservationApi.createReservation).toHaveBeenCalledTimes(1);
    expect(component.uncertainCreate).toEqual({ chargerId: london.id, startAt: '2030-01-01T14:15:00.000Z', durationHours: 1 });
    expect(component.createMessage).toContain('Absence does not prove the write failed');
    expect(component.canCreate).toBe(false);
    expect(reservationApi.getMyReservations).toHaveBeenCalledTimes(2);
    component.acknowledgeUnknownCreate();
    expect(component.canCreate).toBe(true);
    component.createReservation();
    expect(reservationApi.createReservation).toHaveBeenCalledTimes(2);
  });

  it('keeps server cancellation authoritative after a successful create mutation', () => {
    const created = { ...confirmed, durationHours: 1, endAt: '2030-01-01T15:15:00Z' };
    const cancelled = { ...created, status: 'CANCELLED' as const, cancelledAt: '2030-01-01T11:00:00Z' };
    reservationApi.createReservation.mockReturnValue(of(created));
    reservationApi.getMyReservations.mockReturnValueOnce(of(page([cancelled])));
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    component.createReservation();
    expect(component.historyItems).toEqual([cancelled]);
  });

  it('ignores a history read that began before a newer cancellation mutation', () => {
    const staleRead = new Subject<ReservationPage>();
    const cancelled = { ...confirmed, status: 'CANCELLED' as const, cancelledAt: '2030-01-01T11:00:00Z' };
    reservationApi.getMyReservations.mockImplementationOnce(() => staleRead.asObservable())
      .mockReturnValueOnce(of(page([cancelled])));
    const component = fixture.componentInstance;
    component.historyItems = [confirmed];
    component.retryHistory();
    component.askToCancel(confirmed);
    component.cancelReservation();
    staleRead.next(page([confirmed]));
    expect(component.historyItems).toEqual([cancelled]);
  });

  it('paginates before deciding whether an unknown create exists in owner history', () => {
    const matching = { ...confirmed, durationHours: 1, endAt: '2030-01-01T15:15:00Z' };
    reservationApi.createReservation.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 502, statusText: 'Bad Gateway' })));
    reservationApi.getMyReservations.mockReturnValueOnce(of({ ...page(), totalElements: 1, totalPages: 2 }))
      .mockReturnValueOnce(of({ items: [matching], page: 1, size: 50, totalElements: 1, totalPages: 2 }));
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    component.createReservation();
    expect(reservationApi.getMyReservations).toHaveBeenLastCalledWith(1, 50);
    expect(component.uncertainCreate).toBeNull();
    expect(component.createMessage).toContain('matching reservation is confirmed');
    expect(reservationApi.createReservation).toHaveBeenCalledTimes(1);
  });

  it('preserves an uncertain request across session loss without checking it under the new owner', () => {
    reservationApi.createReservation.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 503, statusText: 'Unavailable' })));
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    component.createReservation();
    expect(component.uncertainCreate).not.toBeNull();
    const readsBeforeSessionReplacement = reservationApi.getMyReservations.mock.calls.length;

    sessionState.next('expired');
    sessionState.next('loading');
    sessionState.next('ready');
    expect(component.uncertainCreateNeedsAcknowledgement).toBe(true);
    component.reconcileUnknownCreate();
    expect(reservationApi.getMyReservations).toHaveBeenCalledTimes(readsBeforeSessionReplacement + 1);
    expect(component.canCreate).toBe(false);

    component.acknowledgeUnknownCreate();
    expect(component.uncertainCreate).toBeNull();
    expect(component.canCreate).toBe(true);
  });

  it('keeps a confirmed mutation visible when the follow-up history read fails', () => {
    reservationApi.getMyReservations.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 503 })));
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    component.createReservation();
    expect(component.historyState).toBe('error');
    expect(component.historyItems).toContainEqual(confirmed);
    expect(component.savedButHistoryStale).toBe(true);
  });

  it('resolves an unknown cancellation from authoritative owner history', () => {
    const cancelled = { ...confirmed, status: 'CANCELLED' as const, cancelledAt: '2030-01-01T11:00:00Z' };
    reservationApi.getMyReservations.mockReturnValueOnce(of(page([cancelled])));
    reservationApi.cancelReservation.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 504, statusText: 'Gateway Timeout' })));
    const component = fixture.componentInstance;
    component.historyItems = [confirmed];
    component.askToCancel(confirmed);
    component.cancelReservation();
    expect(component.uncertainCancelId).toBeNull();
    expect(component.cancelMessage).toContain('confirmed by your reservation history');
    expect(reservationApi.cancelReservation).toHaveBeenCalledTimes(1);
  });

  it('requires acknowledgement before retrying a cancellation that still appears confirmed', () => {
    reservationApi.getMyReservations.mockReturnValueOnce(of(page([confirmed])));
    reservationApi.cancelReservation.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 504 })));
    const component = fixture.componentInstance;
    component.historyItems = [confirmed];
    component.askToCancel(confirmed);
    component.cancelReservation();
    expect(component.uncertainCancelId).toBe(confirmed.id);
    expect(component.cancelMessage).toContain('still shows this reservation as confirmed');

    component.askToCancel(confirmed);
    expect(component.cancelTarget).toBeNull();
    component.acknowledgeUnknownCancel();
    expect(component.cancelTarget?.id).toBe(confirmed.id);
    component.cancelReservation();
    expect(reservationApi.cancelReservation).toHaveBeenCalledTimes(2);
    expect(component.historyItems[0].status).toBe('CANCELLED');
  });

  it('does not show a prior owner overlay after session replacement', () => {
    const component = fixture.componentInstance;
    component.onStartTimeInput(eventWithValue('14:15'));
    component.createReservation();
    expect(component.historyItems).toContainEqual(confirmed);
    sessionState.next('expired');
    expect(component.historyItems).toEqual([]);
    sessionState.next('loading');
    sessionState.next('ready');
    expect(component.historyItems).toEqual([]);
  });

  it('validates deep links against the active backend catalogue and does not choose a different charger', () => {
    routeParams.next(convertToParamMap({ chargerId: 'unknown-station' }));
    fixture.detectChanges();
    expect(fixture.componentInstance.invalidChargerId).toBe('unknown-station');
    expect(fixture.componentInstance.selectedChargerId).toBe('');
    expect(fixture.componentInstance.availabilityState).toBe('idle');
    expect(fixture.nativeElement.textContent).toContain('not present in the active catalogue');
  });

  it('prefills a valid planner suggestion, preserves forecast scope, and permits charger/time edits', () => {
    routeParams.next(convertToParamMap({
      handoff: 'planner', windowStatus: 'AVAILABLE', regionId: '13', startAt: '2030-01-01T14:15:00Z',
      durationHours: '2', coverageStatus: 'PARTIAL', freshness: 'STALE',
    }));
    fixture.detectChanges();
    const component = fixture.componentInstance;
    expect(component.plannerHandoff?.valid).toBe(true);
    expect(component.plannerHandoff?.regionId).toBe(13);
    expect(component.selectedChargerId).toBe(london.id);
    expect(component.selectedStartAt).toBe('2030-01-01T14:15:00.000Z');
    expect(component.durationHours).toBe(2);
    expect(fixture.nativeElement.textContent).toContain('PARTIAL coverage');
    expect(fixture.nativeElement.textContent).toContain('STALE fetch');
    expect(fixture.nativeElement.textContent).toContain('not charger-specific');
    expect(fixture.nativeElement.textContent).not.toContain('76.5');

    component.selectCharger(eventWithValue(edinburgh.id));
    fixture.detectChanges();
    expect(component.selectedStartAt).toBe('2030-01-01T14:15:00.000Z');
    expect(component.plannerHandoffNotice).toContain('selected charger is in South Scotland');
    component.onStartTimeInput(eventWithValue('15:45'));
    expect(component.selectedStartAt).toBe('2030-01-01T15:45:00.000Z');
  });

  it('rejects expired or non-available planner links without shifting their start', () => {
    routeParams.next(convertToParamMap({
      handoff: 'planner', windowStatus: 'AVAILABLE', regionId: '13', startAt: '2030-01-01T09:00:00Z',
      durationHours: '3', coverageStatus: 'COMPLETE', freshness: 'FRESH',
    }));
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedStartAt).toBeNull();
    expect(fixture.componentInstance.startTimeInput).toBe('');
    expect(fixture.componentInstance.durationHours).toBe(3);
    expect(fixture.componentInstance.plannerHandoffNotice).toContain('has passed');
    expect(fixture.nativeElement.querySelector('input[type="time"]')?.disabled).toBe(false);

    routeParams.next(convertToParamMap({
      handoff: 'planner', windowStatus: 'NO_WINDOW', regionId: '13', startAt: '2030-01-01T15:00:00Z',
      durationHours: '2', coverageStatus: 'COMPLETE', freshness: 'FRESH',
    }));
    expect(fixture.componentInstance.selectedStartAt).toBeNull();
    expect(fixture.componentInstance.plannerHandoffNotice).toContain('not a current available window');
  });

  it('preselects a charger only when it matches regional scope and keeps national handoffs distinct', () => {
    routeParams.next(convertToParamMap({
      handoff: 'planner', windowStatus: 'AVAILABLE', regionId: '7', startAt: '2030-01-01T15:00:00Z',
      durationHours: '1', coverageStatus: 'COMPLETE', freshness: 'FRESH',
    }));
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedChargerId).toBe('');
    expect(fixture.componentInstance.noChargerInPlannerRegion).toBe(true);
    expect(fixture.componentInstance.plannerHandoffNotice).toContain('No active demo charger is listed');
    fixture.componentInstance.selectCharger(eventWithValue(edinburgh.id));
    expect(fixture.componentInstance.plannerHandoffNotice).toContain('came from South Wales');
    expect(fixture.componentInstance.plannerHandoffNotice).toContain('selected charger is in South Scotland');

    routeParams.next(convertToParamMap({
      handoff: 'planner', windowStatus: 'AVAILABLE', startAt: '2030-01-01T15:00:00Z',
      durationHours: '1', coverageStatus: 'COMPLETE', freshness: 'FRESH',
    }));
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedChargerId).toBe(london.id);
    expect(fixture.componentInstance.plannerHandoffNotice).toContain('national grid forecast');
  });

  it('clears a charger removed from the active catalogue and shows the empty state', () => {
    chargingApi.retryChargers.mockReturnValue(of([]));
    fixture.componentInstance.retryChargers();
    fixture.detectChanges();
    expect(fixture.componentInstance.chargers).toEqual([]);
    expect(fixture.componentInstance.selectedChargerId).toBe('');
    expect(fixture.componentInstance.availabilityState).toBe('idle');
    expect(fixture.nativeElement.textContent).toContain('No active demo chargers are available');
  });

  it('requires explicit cancellation confirmation and applies only the server cancellation DTO', () => {
    const cancelled = { ...confirmed, status: 'CANCELLED' as const, cancelledAt: '2030-01-01T11:00:00Z' };
    reservationApi.getMyReservations.mockReturnValueOnce(of(page([confirmed])))
      .mockReturnValueOnce(of(page([cancelled])));
    fixture.componentInstance.retryHistory();
    fixture.detectChanges();
    const cancel = [...fixture.nativeElement.querySelectorAll('.cancel-link')]
      .find((button: HTMLButtonElement) => button.textContent?.includes('Cancel reservation')) as HTMLButtonElement;
    expect(cancel).toBeTruthy();
    cancel.click();
    fixture.detectChanges();
    expect(reservationApi.cancelReservation).not.toHaveBeenCalled();
    (fixture.nativeElement.querySelector('.danger-button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(reservationApi.cancelReservation).toHaveBeenCalledWith(confirmed.id);
    expect(fixture.componentInstance.historyItems[0].status).toBe('CANCELLED');
    expect(fixture.componentInstance.cancelMessage).toContain('confirmed by the server');
  });
});
