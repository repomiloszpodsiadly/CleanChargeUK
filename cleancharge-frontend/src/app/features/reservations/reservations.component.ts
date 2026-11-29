import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectorRef, Component, DestroyRef, OnDestroy, OnInit, inject } from '@angular/core';
import { ActivatedRoute, ParamMap } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription, catchError, map, of } from 'rxjs';

import {
  Charger,
  ChargerAvailability,
  CreateReservationRequest,
  Reservation,
} from '../../core/models/charging.model';
import { ChargingApiService } from '../../core/services/charging-api.service';
import { MutationNotSentError, ReservationApiService, isHttpStatus, isUncertainMutationOutcome } from '../../core/services/reservation-api.service';
import { SessionService, SessionState } from '../../core/services/session.service';
import {
  LondonWallTimeCandidate,
  addCalendarDays,
  formatLondonClock,
  formatLondonInstant,
  londonDateBounds,
  londonDateKey,
  londonDateTimeInputParts,
  londonWallTimeCandidates,
  parseLondonInstant,
} from '../../shared/london-time';
import { DNO_REGION_BY_ID, displayNameForRegion } from '../explore/dno-region-catalog';

type ResourceState = 'idle' | 'loading' | 'ready' | 'error';
type SlotState = 'free' | 'busy' | 'unknown';

interface CalendarSlot {
  instant: string;
  label: string;
  state: SlotState;
  past: boolean;
}

interface PlannerHandoff {
  regionId: number | null;
  scopeLabel: string;
  coverageStatus: 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE' | 'UNKNOWN';
  freshness: 'FRESH' | 'STALE' | 'UNKNOWN';
  valid: boolean;
}

@Component({
  selector: 'app-reservations',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './reservations.component.html',
  styleUrl: './reservations.component.css',
})
export class ReservationsComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly chargingApi = inject(ChargingApiService);
  private readonly api = inject(ReservationApiService);
  private readonly session = inject(SessionService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly changeDetector = inject(ChangeDetectorRef);
  private availabilityRequest = new Subscription();
  private historyRequest = new Subscription();
  private activeAvailabilityKey = '';
  private historyPage = 0;
  private historyTotalPages = 0;
  private historyLoadedOnce = false;
  private historyRequestId = 0;
  private historyCycleId = 0;
  private mutationGeneration = 0;
  private ownerGeneration = 0;
  private lastSessionState: SessionState = 'idle';
  private authoritativeHistory: readonly Reservation[] = [];
  private uncertainCreateOwnerGeneration: number | null = null;
  private uncertainCancelOwnerGeneration: number | null = null;
  private readonly localMutationRecords = new Map<string, Reservation>();
  private activeCreateMutation: { request: CreateReservationRequest; ownerGeneration: number } | null = null;
  private activeCancelMutation: { reservationId: string; chargerId: string; ownerGeneration: number } | null = null;
  private queryChargerId: string | null = null;
  private lastHandoffQuery = false;

  sessionState: SessionState = 'idle';
  sessionError: string | null = null;
  chargersState: ResourceState = 'loading';
  chargers: readonly Charger[] = [];
  selectedChargerId = '';
  invalidChargerId: string | null = null;
  chargerError: string | null = null;
  plannerHandoff: PlannerHandoff | null = null;
  plannerHandoffError: string | null = null;
  noChargerInPlannerRegion = false;
  selectedDate = '';
  startTimeInput = '';
  selectedStartAt: string | null = null;
  selectedOffsetLabel = '';
  ambiguousCandidates: readonly LondonWallTimeCandidate[] = [];
  durationHours = 1;
  now = Date.now();
  dateError: string | null = null;
  startError: string | null = null;
  availabilityState: ResourceState = 'idle';
  availability: ChargerAvailability | null = null;
  availabilityError: string | null = null;
  historyState: ResourceState = 'idle';
  historyError: string | null = null;
  historyItems: readonly Reservation[] = [];
  historyTotal = 0;
  createPending = false;
  createMessage: string | null = null;
  createMessageKind: 'success' | 'error' | 'warning' | null = null;
  uncertainCreate: CreateReservationRequest | null = null;
  uncertainCancelId: string | null = null;
  cancelTarget: Reservation | null = null;
  cancelPendingId: string | null = null;
  cancelMessage: string | null = null;
  cancelUncertain = false;
  savedButHistoryStale = false;

  get selectedCharger(): Charger | null {
    return this.chargers.find((charger) => charger.id === this.selectedChargerId) ?? null;
  }

  get plannerHandoffNotice(): string | null {
    const handoff = this.plannerHandoff;
    if (handoff === null) return null;
    if (this.plannerHandoffError) return this.plannerHandoffError;
    if (this.noChargerInPlannerRegion) {
      return `No active demo charger is listed for ${handoff.scopeLabel}. Choose another charger; the suggested time remains editable.`;
    }
    if (handoff.regionId === null) {
      return 'This suggestion uses the Great Britain national grid forecast. It is not a local or charger-specific forecast.';
    }
    if (this.selectedCharger && this.selectedCharger.regionId !== handoff.regionId) {
      return `This grid recommendation came from ${handoff.scopeLabel}, while the selected charger is in ${displayNameForRegion(this.selectedCharger.regionId)}. Choose or edit the time yourself; this forecast is not charger-specific.`;
    }
    return `Suggested window from the ${handoff.scopeLabel} grid planner. The forecast is not charger-specific.`;
  }

  get dateBounds() {
    return londonDateBounds(this.selectedDate);
  }

  get selectedEndAt(): string | null {
    const start = this.selectedStartAt === null ? NaN : Date.parse(this.selectedStartAt);
    if (!Number.isFinite(start) || !Number.isInteger(this.durationHours) || this.durationHours < 1 || this.durationHours > 6) return null;
    return new Date(start + this.durationHours * 60 * 60 * 1000).toISOString();
  }

  get candidateState(): SlotState {
    if (this.selectedStartAt === null || this.selectedEndAt === null || this.availability === null) return 'unknown';
    return this.intervalState(this.selectedStartAt, this.selectedEndAt);
  }

  get canCreate(): boolean {
    return this.sessionState === 'ready' && this.selectedCharger !== null && !this.createPending
      && this.uncertainCreate === null
      && this.selectedStartAt !== null && this.selectedEndAt !== null && this.candidateState === 'free'
      && !this.isOwnInterval(this.selectedStartAt, this.selectedEndAt);
  }

  get uncertainCreateNeedsAcknowledgement(): boolean {
    return this.uncertainCreate !== null && this.uncertainCreateOwnerGeneration !== this.ownerGeneration;
  }

  get uncertainCancelNeedsAcknowledgement(): boolean {
    return this.uncertainCancelId !== null && this.uncertainCancelOwnerGeneration !== this.ownerGeneration;
  }

  get sessionExpiryAt(): string | null {
    const value = this.session.expiresAt;
    return typeof value === 'string' && Number.isFinite(Date.parse(value)) ? value : null;
  }

  get selectedBookingOutlivesSession(): boolean {
    const expiry = this.sessionExpiryAt;
    return expiry !== null && this.selectedEndAt !== null && Date.parse(this.selectedEndAt) > Date.parse(expiry);
  }

  get calendarSlots(): readonly CalendarSlot[] {
    const bounds = this.dateBounds;
    if (bounds === null) return [];
    const from = Date.parse(bounds.from);
    const to = Date.parse(bounds.to);
    const slots: CalendarSlot[] = [];
    for (let start = from; start < to; start += 30 * 60 * 1000) {
      const instant = new Date(start).toISOString();
      const end = new Date(start + this.durationHours * 60 * 60 * 1000).toISOString();
      slots.push({
        instant,
        label: formatLondonClock(instant),
        state: this.intervalState(instant, end),
        past: start < this.now,
      });
    }
    return slots;
  }

  get upcomingReservationCount(): number {
    return this.historyItems.filter((reservation) => reservation.status === 'CONFIRMED' && Date.parse(reservation.endAt) > this.now).length;
  }

  ngOnInit(): void {
    this.now = Date.now();
    this.selectedDate = londonDateKey(new Date(this.now).toISOString()) ?? '';
    this.session.state$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((state) => {
      if (this.lastSessionState === 'ready' && state !== 'ready') this.invalidateCurrentOwner();
      if (state === 'ready' && this.lastSessionState !== 'ready') {
        this.ownerGeneration++;
        this.clearPrivateHistory();
      }
      this.sessionState = state;
      if (state === 'ready' && !this.historyLoadedOnce) this.loadHistory(true);
      if (state === 'expired') {
        this.sessionError = 'This browser booking session expired or its cookie was lost. Past reservations may no longer be accessible.';
      } else if (state === 'ready') {
        this.sessionError = null;
      }
      this.lastSessionState = state;
      this.changeDetector.markForCheck();
    });
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      this.queryChargerId = params.get('chargerId');
      if (params.get('handoff') === 'planner') {
        this.readPlannerHandoff(params);
        this.lastHandoffQuery = true;
      } else if (this.lastHandoffQuery) {
        this.clearPlannerHandoff();
        this.lastHandoffQuery = false;
      }
      this.applyDeepLinkedCharger();
      this.changeDetector.markForCheck();
    });
    this.chargingApi.getChargers().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (chargers) => {
        this.chargers = chargers.filter((charger) => charger.active);
        this.chargersState = 'ready';
        this.chargerError = null;
        this.applyDeepLinkedCharger();
        this.changeDetector.markForCheck();
      },
      error: () => {
        this.chargersState = 'error';
        this.chargerError = 'The charger catalogue could not be loaded. Retry to choose a bookable charger.';
        this.changeDetector.markForCheck();
      },
    });
    this.session.bootstrap().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      error: () => { this.sessionError = 'The anonymous booking session could not be started. Retry when the service is available.'; },
    });
  }

  ngOnDestroy(): void {
    this.availabilityRequest.unsubscribe();
    this.historyRequest.unsubscribe();
  }

  retryChargers(): void {
    this.chargersState = 'loading';
    this.chargerError = null;
    this.chargingApi.retryChargers().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (chargers) => {
        this.chargers = chargers.filter((charger) => charger.active);
        this.chargersState = 'ready';
        this.applyDeepLinkedCharger();
        this.changeDetector.markForCheck();
      },
      error: () => {
        this.chargersState = 'error';
        this.chargerError = 'The charger catalogue is still unavailable. Your other page data is unchanged.';
        this.changeDetector.markForCheck();
      },
    });
  }

  retrySession(): void {
    const request$ = this.sessionState === 'expired' ? this.session.recoverExpiredSession() : this.session.retryBootstrap();
    this.sessionError = null;
    request$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      error: () => { this.sessionError = 'The anonymous session could not be established. Please retry.'; },
    });
  }

  selectCharger(event: Event): void {
    if (this.createPending) return;
    this.selectedChargerId = (event.target as HTMLSelectElement).value;
    this.invalidChargerId = null;
    this.noChargerInPlannerRegion = false;
    this.availability = null;
    this.activeAvailabilityKey = '';
    this.loadAvailability();
  }

  onDateInput(event: Event): void {
    if (this.createPending) return;
    const date = (event.target as HTMLInputElement).value;
    if (londonDateBounds(date) === null) {
      this.dateError = 'Choose a valid London calendar date.';
      return;
    }
    this.now = Date.now();
    this.selectedDate = date;
    this.dateError = null;
    this.availability = null;
    this.activeAvailabilityKey = '';
    this.revalidateWallTimeForDate();
    this.loadAvailability();
  }

  changeDay(offset: number): void {
    const date = addCalendarDays(this.selectedDate, offset);
    if (date === null) return;
    this.setDate(date);
  }

  goToToday(): void {
    this.now = Date.now();
    const today = londonDateKey(new Date(this.now).toISOString());
    if (today !== null) this.setDate(today);
  }

  retryAvailability(): void {
    this.activeAvailabilityKey = '';
    this.loadAvailability(true);
  }

  setSuggestedStart(instant: string): void {
    if (this.createPending || this.slotStateForCandidate(instant) === 'busy' || Date.parse(instant) < this.now) return;
    const parts = londonDateTimeInputParts(instant);
    if (parts === null) return;
    this.selectedDate = parts.date;
    this.startTimeInput = parts.time;
    this.selectedStartAt = instant;
    this.selectedOffsetLabel = parts.offsetLabel;
    this.ambiguousCandidates = [];
    this.dateError = null;
    this.startError = null;
    this.now = Date.now();
    this.ensureCandidateCoverage();
  }

  onStartTimeInput(event: Event): void {
    if (this.createPending) return;
    this.startTimeInput = (event.target as HTMLInputElement).value;
    this.now = Date.now();
    const candidates = londonWallTimeCandidates(this.selectedDate, this.startTimeInput);
    this.ambiguousCandidates = candidates;
    this.selectedStartAt = null;
    this.selectedOffsetLabel = '';
    if (candidates.length === 0) {
      this.startError = 'That local time does not exist in London because the clocks move forward. Choose another time.';
      return;
    }
    this.startError = null;
    if (candidates.length > 1) {
      this.startError = 'This London time occurs twice. Choose the GMT or BST occurrence.';
      return;
    }
    this.chooseWallTimeCandidate(candidates[0]);
  }

  chooseWallTimeCandidate(candidate: LondonWallTimeCandidate): void {
    if (this.createPending || !this.ambiguousCandidates.some((item) => item.instant === candidate.instant)
        && this.ambiguousCandidates.length > 1) return;
    if (Date.parse(candidate.instant) < this.now) {
      this.selectedStartAt = null;
      this.startError = 'Choose a start time in the future.';
      return;
    }
    this.selectedStartAt = candidate.instant;
    this.selectedOffsetLabel = candidate.offsetLabel;
    this.startError = null;
    this.ambiguousCandidates = [];
    this.ensureCandidateCoverage();
  }

  selectDuration(event: Event): void {
    if (this.createPending) return;
    const duration = Number((event.target as HTMLSelectElement).value);
    if (!Number.isInteger(duration) || duration < 1 || duration > 6) return;
    this.durationHours = duration;
    this.ensureCandidateCoverage();
  }

  formatInstant(value: string): string {
    return formatLondonInstant(value);
  }

  chargerName(chargerId: string): string {
    return this.chargers.find((charger) => charger.id === chargerId)?.name ?? chargerId;
  }

  slotLabel(state: SlotState): string {
    if (state === 'unknown') return 'Availability not checked';
    if (state === 'busy') return 'Booked';
    return 'Free for selected duration';
  }

  isOwnBusySlot(instant: string): boolean {
    const end = new Date(Date.parse(instant) + this.durationHours * 60 * 60 * 1000).toISOString();
    return this.availability?.busy.some((busy) => this.isOwnInterval(busy.startAt, busy.endAt)
      && Date.parse(busy.startAt) < Date.parse(end) && Date.parse(busy.endAt) > Date.parse(instant)) ?? false;
  }

  createReservation(): void {
    if (this.createPending || this.uncertainCreate !== null || !this.canCreate) return;
    this.now = Date.now();
    const charger = this.selectedCharger;
    const startAt = this.selectedStartAt;
    const endAt = this.selectedEndAt;
    if (!charger || !startAt || !endAt || this.durationHours < 1 || this.durationHours > 6) {
      this.createMessage = 'Choose a charger, a valid future London start time, and a duration from 1 to 6 hours.';
      this.createMessageKind = 'error';
      return;
    }
    if (Date.parse(startAt) < this.now) {
      this.startError = 'Choose a start time in the future.';
      return;
    }
    if (this.candidateState !== 'free') {
      this.createMessage = this.candidateState === 'busy'
        ? 'This interval is occupied. Choose another start time.'
        : 'Availability for the full interval is unknown. Load availability before booking.';
      this.createMessageKind = 'warning';
      return;
    }
    const request: CreateReservationRequest = Object.freeze({ chargerId: charger.id, startAt, durationHours: this.durationHours });
    this.invalidateHistoryReadsForMutation();
    const ownerGeneration = this.ownerGeneration;
    this.activeCreateMutation = { request, ownerGeneration };
    this.createPending = true;
    this.createMessage = 'Submitting this exact charger, start time, and duration...';
    this.createMessageKind = 'warning';
    this.api.createReservation(request).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (reservation) => {
        if (ownerGeneration !== this.ownerGeneration) return;
        this.activeCreateMutation = null;
        this.invalidateHistoryReadsForMutation();
        this.createPending = false;
        this.rememberConfirmedReservation(reservation);
        this.createMessage = 'Reservation confirmed by the server.';
        this.createMessageKind = 'success';
        this.savedButHistoryStale = false;
        this.loadHistory(true);
        this.retryAvailability();
      },
      error: (error: unknown) => {
        if (ownerGeneration !== this.ownerGeneration) return;
        this.activeCreateMutation = null;
        this.handleCreateError(error, request, ownerGeneration);
      },
    });
  }

  reconcileUnknownCreate(): void {
    if (!this.uncertainCreate) return;
    if (this.uncertainCreateNeedsAcknowledgement || this.sessionState !== 'ready') {
      this.createMessage = 'The original browser session is no longer available. This request cannot be checked under a different identity; acknowledge the unknown result before making another booking.';
      this.createMessageKind = 'warning';
      return;
    }
    this.createMessage = 'Checking your reservation history for the exact charger and interval. A missing first page is not treated as failure.';
    this.createMessageKind = 'warning';
    this.loadHistory(true);
  }

  acknowledgeUnknownCreate(): void {
    if (!this.uncertainCreate) return;
    this.uncertainCreate = null;
    this.uncertainCreateOwnerGeneration = null;
    this.createMessage = 'The previous booking may still exist. You acknowledged that risk; any new booking requires a separate confirmation.';
    this.createMessageKind = 'warning';
  }

  retryHistory(): void {
    this.loadHistory(true);
    this.changeDetector.markForCheck();
  }

  loadMoreReservations(): void {
    if (this.historyState === 'loading' || this.historyPage + 1 >= this.historyTotalPages) return;
    this.loadHistory(false);
  }

  askToCancel(reservation: Reservation): void {
    if (reservation.status !== 'CONFIRMED' || this.cancelPendingId !== null || this.uncertainCancelId !== null) return;
    this.cancelTarget = reservation;
    this.cancelMessage = null;
    this.cancelUncertain = false;
  }

  cancelReservation(): void {
    const target = this.cancelTarget;
    if (!target || target.status !== 'CONFIRMED' || this.cancelPendingId !== null || this.uncertainCancelId !== null) return;
    this.cancelPendingId = target.id;
    this.invalidateHistoryReadsForMutation();
    const ownerGeneration = this.ownerGeneration;
    this.activeCancelMutation = { reservationId: target.id, chargerId: target.chargerId, ownerGeneration };
    this.cancelMessage = 'Cancelling this reservation...';
    this.api.cancelReservation(target.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (reservation) => {
        if (ownerGeneration !== this.ownerGeneration) return;
        this.activeCancelMutation = null;
        this.invalidateHistoryReadsForMutation();
        this.cancelPendingId = null;
        this.cancelTarget = null;
        this.cancelMessage = 'Cancellation confirmed by the server.';
        this.cancelUncertain = false;
        this.uncertainCancelId = null;
        this.uncertainCancelOwnerGeneration = null;
        this.rememberConfirmedReservation(reservation);
        this.loadHistory(true);
        if (reservation.chargerId === this.selectedChargerId) this.retryAvailability();
      },
      error: (error: unknown) => {
        if (ownerGeneration !== this.ownerGeneration) return;
        this.activeCancelMutation = null;
        this.invalidateHistoryReadsForMutation();
        this.cancelPendingId = null;
        if (isUncertainMutationOutcome(error)) {
          this.uncertainCancelId = target.id;
          this.uncertainCancelOwnerGeneration = ownerGeneration;
          this.cancelTarget = null;
          this.cancelUncertain = true;
          this.cancelMessage = 'Cancellation result unknown. Check this reservation in your history; a new cancellation requires acknowledgement if it still appears confirmed.';
          this.loadHistory(true);
        } else if (isHttpStatus(error, 404)) {
          this.cancelMessage = 'This reservation could not be found in this session. Refreshing your history.';
          this.loadHistory(true);
        } else if (isHttpStatus(error, 401)) {
          this.cancelMessage = 'The booking session expired. The reservation was not reported as cancelled.';
        } else if (error instanceof MutationNotSentError) {
          this.cancelMessage = 'The booking session could not be established, so this cancellation request was not sent.';
        } else {
          this.cancelMessage = this.problemMessage(error, 'Cancellation could not be confirmed. Your reservation remains in history.');
        }
      },
    });
  }

  clearCancelConfirmation(): void {
    if (this.cancelPendingId !== null || this.uncertainCancelId !== null) return;
    this.cancelTarget = null;
    this.cancelUncertain = false;
  }

  acknowledgeUnknownCancel(): void {
    if (!this.uncertainCancelId) return;
    const id = this.uncertainCancelId;
    this.uncertainCancelId = null;
    this.uncertainCancelOwnerGeneration = null;
    this.cancelUncertain = false;
    this.cancelMessage = 'The cancellation result remains unknown. You acknowledged that risk; review the reservation and confirm a new cancellation manually if needed.';
    this.cancelTarget = this.historyItems.find((item) => item.id === id && item.status === 'CONFIRMED') ?? null;
  }

  isUpcoming(reservation: Reservation): boolean {
    return reservation.status === 'CONFIRMED' && Date.parse(reservation.endAt) > this.now;
  }

  private applyDeepLinkedCharger(): void {
    if (this.chargersState !== 'ready') return;
    if (this.queryChargerId !== null) {
      const linked = this.chargers.find((charger) => charger.id === this.queryChargerId);
      if (!linked) {
        this.selectedChargerId = '';
        this.invalidChargerId = this.queryChargerId;
        this.availability = null;
        this.availabilityState = 'idle';
        this.activeAvailabilityKey = '';
        this.availabilityRequest.unsubscribe();
        return;
      }
      this.invalidChargerId = null;
      this.noChargerInPlannerRegion = false;
      if (this.selectedChargerId !== linked.id) {
        this.selectedChargerId = linked.id;
        this.loadAvailability();
      } else if (this.availability === null && this.activeAvailabilityKey === '') {
        this.loadAvailability();
      }
      return;
    }
    this.invalidChargerId = null;
    if (this.plannerHandoff !== null) {
      const preferredCharger = this.plannerHandoff.regionId === null
        ? this.chargers[0]
        : this.chargers.find((charger) => charger.regionId === this.plannerHandoff?.regionId);
      this.noChargerInPlannerRegion = this.plannerHandoff.regionId !== null && preferredCharger === undefined;
      const nextChargerId = preferredCharger?.id ?? '';
      if (this.selectedChargerId !== nextChargerId) {
        this.selectedChargerId = nextChargerId;
        this.availability = null;
        this.activeAvailabilityKey = '';
        if (nextChargerId) this.loadAvailability();
        else {
          this.availabilityState = 'idle';
          this.availabilityRequest.unsubscribe();
        }
      } else if (nextChargerId && this.availability === null && this.activeAvailabilityKey === '') {
        this.loadAvailability();
      }
      return;
    }
    this.noChargerInPlannerRegion = false;
    if (this.selectedChargerId && !this.chargers.some((charger) => charger.id === this.selectedChargerId)) {
      this.selectedChargerId = '';
      this.availability = null;
      this.availabilityState = 'idle';
      this.activeAvailabilityKey = '';
      this.availabilityRequest.unsubscribe();
    }
    if (!this.selectedChargerId && this.chargers.length > 0) {
      this.selectedChargerId = this.chargers[0].id;
      this.loadAvailability();
    }
  }

  private readPlannerHandoff(params: ParamMap): void {
    this.plannerHandoffError = null;
    this.noChargerInPlannerRegion = false;
    const regionValue = params.get('regionId');
    const numericRegion = regionValue === null ? null : Number(regionValue);
    const regionValid = regionValue === null
      || (Number.isInteger(numericRegion) && numericRegion !== null && DNO_REGION_BY_ID.has(numericRegion));
    const regionId = regionValid ? numericRegion : null;
    const coverageValue = params.get('coverageStatus');
    const coverageStatus: PlannerHandoff['coverageStatus'] = coverageValue === 'COMPLETE' || coverageValue === 'PARTIAL' || coverageValue === 'UNAVAILABLE'
      ? coverageValue : 'UNKNOWN';
    const freshnessValue = params.get('freshness');
    const freshness: PlannerHandoff['freshness'] = freshnessValue === 'FRESH' || freshnessValue === 'STALE'
      ? freshnessValue : 'UNKNOWN';
    const rawStartAt = params.get('startAt');
    const parsedStart = parseLondonInstant(rawStartAt);
    const durationValue = params.get('durationHours');
    const durationValid = durationValue !== null && /^[1-6]$/.test(durationValue);
    const durationHours = durationValid ? Number(durationValue) : null;
    if (durationHours !== null) this.durationHours = durationHours;

    if (params.get('windowStatus') !== 'AVAILABLE') {
      this.plannerHandoffError = 'The linked planner result is not a current available window. Choose a time manually.';
    } else if (!regionValid) {
      this.plannerHandoffError = 'The planner region in this link is invalid. Choose a charger and time manually.';
    } else if (!durationValid) {
      this.plannerHandoffError = 'The linked planner duration is invalid. Choose a duration from 1 to 6 hours.';
    } else if (coverageStatus === 'UNAVAILABLE') {
      this.plannerHandoffError = 'The planner had no usable forecast coverage. Choose a time manually.';
    } else if (parsedStart === null) {
      this.plannerHandoffError = 'The linked planner start time is invalid. Choose a time manually.';
    } else if (parsedStart <= this.now) {
      this.plannerHandoffError = 'The linked planner window has passed. Choose a new future time; it was not shifted automatically.';
    }

    const valid = this.plannerHandoffError === null;
    this.plannerHandoff = {
      regionId,
      scopeLabel: regionId === null ? 'Great Britain national' : displayNameForRegion(regionId),
      coverageStatus,
      freshness,
      valid,
    };
    this.selectedStartAt = null;
    this.startTimeInput = '';
    this.selectedOffsetLabel = '';
    this.ambiguousCandidates = [];
    this.startError = null;
    if (valid && parsedStart !== null) {
      const parts = londonDateTimeInputParts(new Date(parsedStart).toISOString());
      if (parts !== null) {
        this.selectedDate = parts.date;
        this.startTimeInput = parts.time;
        this.selectedStartAt = new Date(parsedStart).toISOString();
        this.selectedOffsetLabel = parts.offsetLabel;
      }
    }
    this.availability = null;
    this.activeAvailabilityKey = '';
  }

  private clearPlannerHandoff(): void {
    this.plannerHandoff = null;
    this.plannerHandoffError = null;
    this.noChargerInPlannerRegion = false;
    this.selectedDate = londonDateKey(new Date(this.now).toISOString()) ?? this.selectedDate;
    this.startTimeInput = '';
    this.selectedStartAt = null;
    this.selectedOffsetLabel = '';
    this.durationHours = 1;
    this.availability = null;
    this.activeAvailabilityKey = '';
    this.loadAvailability();
  }

  private setDate(date: string): void {
    if (this.createPending || londonDateBounds(date) === null) return;
    this.now = Date.now();
    this.selectedDate = date;
    this.dateError = null;
    this.availability = null;
    this.activeAvailabilityKey = '';
    this.revalidateWallTimeForDate();
    this.loadAvailability();
  }

  private revalidateWallTimeForDate(): void {
    if (!this.startTimeInput) return;
    const candidates = londonWallTimeCandidates(this.selectedDate, this.startTimeInput);
    this.ambiguousCandidates = candidates;
    this.selectedStartAt = null;
    this.selectedOffsetLabel = '';
    if (candidates.length === 0) {
      this.startError = 'That local time does not exist in London on this date. Choose another time.';
    } else if (candidates.length > 1) {
      this.startError = 'This London time occurs twice. Choose the GMT or BST occurrence.';
    } else if (Date.parse(candidates[0].instant) < this.now) {
      this.startError = 'Choose a start time in the future.';
      this.ambiguousCandidates = [];
    } else {
      this.startError = null;
      this.chooseWallTimeCandidate(candidates[0]);
    }
  }

  private loadAvailability(force = false, extendTo: string | null = null): void {
    const charger = this.selectedCharger;
    const bounds = this.dateBounds;
    if (!charger || !bounds) {
      this.availabilityState = 'idle';
      this.availability = null;
      this.availabilityRequest.unsubscribe();
      return;
    }
    const candidateEnd = this.selectedEndAt;
    const requestedEnd = extendTo ?? (candidateEnd !== null && Date.parse(candidateEnd) > Date.parse(bounds.to) ? candidateEnd : null);
    const to = requestedEnd !== null && Date.parse(requestedEnd) > Date.parse(bounds.to) ? requestedEnd : bounds.to;
    const key = `${charger.id}|${bounds.from}|${to}`;
    if (!force && key === this.activeAvailabilityKey) return;
    this.activeAvailabilityKey = key;
    this.availabilityState = 'loading';
    this.availabilityError = null;
    this.availability = null;
    this.availabilityRequest.unsubscribe();
    this.availabilityRequest = this.api.getAvailability(charger.id, bounds.from, to).pipe(
      map((availability) => ({ key, availability })),
      catchError((error: unknown) => of({ key, error })),
    ).subscribe((result) => {
      if (result.key !== this.activeAvailabilityKey) return;
      if ('error' in result) {
        this.availabilityState = 'error';
        this.availabilityError = this.problemMessage(result.error, 'Availability could not be loaded. Unknown time is not treated as free.');
      } else {
        this.availability = result.availability;
        this.availabilityState = 'ready';
        this.availabilityError = null;
      }
      this.changeDetector.markForCheck();
    });
  }

  private ensureCandidateCoverage(): void {
    const bounds = this.dateBounds;
    const endAt = this.selectedEndAt;
    if (bounds !== null && endAt !== null && Date.parse(endAt) > Date.parse(bounds.to)) {
      const existingTo = this.availability === null ? 0 : Date.parse(this.availability.to);
      if (Date.parse(endAt) > existingTo) this.loadAvailability(false, endAt);
    }
  }

  private slotStateForCandidate(startAt: string): SlotState {
    const endAt = new Date(Date.parse(startAt) + this.durationHours * 60 * 60 * 1000).toISOString();
    return this.intervalState(startAt, endAt);
  }

  private intervalState(startAt: string, endAt: string): SlotState {
    const availability = this.availability;
    if (!availability) return 'unknown';
    const start = Date.parse(startAt);
    const end = Date.parse(endAt);
    if (start < Date.parse(availability.from) || end > Date.parse(availability.to)) return 'unknown';
    return availability.busy.some((busy) => Date.parse(busy.startAt) < end && Date.parse(busy.endAt) > start)
      ? 'busy'
      : 'free';
  }

  private loadHistory(reset: boolean): void {
    if (this.sessionState !== 'ready') return;
    if (reset) {
      this.historyCycleId++;
      this.authoritativeHistory = [];
      this.historyPage = 0;
      this.historyTotalPages = 0;
      this.historyTotal = 0;
      this.historyLoadedOnce = false;
      this.rebuildVisibleHistory();
    }
    const page = reset ? 0 : this.historyPage + 1;
    this.historyState = 'loading';
    this.historyError = null;
    this.historyRequest.unsubscribe();
    const requestId = ++this.historyRequestId;
    const historyCycleId = this.historyCycleId;
    const mutationGeneration = this.mutationGeneration;
    const ownerGeneration = this.ownerGeneration;
    this.historyRequest = this.api.getMyReservations(page, 50).subscribe({
      next: (response) => {
        if (requestId !== this.historyRequestId || mutationGeneration !== this.mutationGeneration
            || ownerGeneration !== this.ownerGeneration || historyCycleId !== this.historyCycleId) return;
        this.historyPage = response.page;
        this.historyTotalPages = response.totalPages;
        this.historyTotal = response.totalElements;
        for (const reservation of response.items) this.localMutationRecords.delete(reservation.id);
        this.authoritativeHistory = this.mergeReservations(this.authoritativeHistory, response.items);
        this.rebuildVisibleHistory();
        this.historyState = 'ready';
        this.historyLoadedOnce = true;
        this.savedButHistoryStale = false;
        this.reconcileUncertainMutationsFromLoadedPage();
        const sameOwnerUncertainty = (this.uncertainCreate !== null
          && this.uncertainCreateOwnerGeneration === this.ownerGeneration)
          || (this.uncertainCancelId !== null && this.uncertainCancelOwnerGeneration === this.ownerGeneration);
        if (sameOwnerUncertainty && (this.uncertainCreate !== null || this.uncertainCancelId !== null)) {
          if (response.page + 1 < response.totalPages && response.page < 9) {
            this.loadHistory(false);
            return;
          }
          if (this.uncertainCreate && !this.findMatchingCreate(this.uncertainCreate, this.authoritativeHistory)) {
            this.createMessage = response.page + 1 < response.totalPages
              ? `No match was found in the first ${response.page + 1} history pages. More history remains; the booking result is still unknown.`
              : `No matching booking was found in ${response.page + 1} history page(s). Absence does not prove the write failed; the result remains unknown.`;
            this.createMessageKind = 'warning';
          }
          if (this.uncertainCancelId && !this.authoritativeHistory.some((item) => item.id === this.uncertainCancelId)) {
            this.cancelMessage = response.page + 1 < response.totalPages
              ? `The reservation was not found in the first ${response.page + 1} history pages. More history remains; the cancellation result is still unknown.`
              : `The reservation was not found in ${response.page + 1} history page(s). Absence does not prove cancellation; the result remains unknown.`;
            this.cancelUncertain = true;
          }
        }
        this.changeDetector.markForCheck();
      },
      error: (error: unknown) => {
        if (requestId !== this.historyRequestId || mutationGeneration !== this.mutationGeneration
            || ownerGeneration !== this.ownerGeneration || historyCycleId !== this.historyCycleId) return;
        this.historyState = 'error';
        this.historyError = this.problemMessage(error, 'My Reservations could not be loaded. Retry the read when ready.');
        if ([...this.localMutationRecords.values()].some((reservation) => reservation.status === 'CONFIRMED')) {
          this.savedButHistoryStale = true;
          this.createMessage = 'The reservation was saved, but My Reservations did not refresh. Retry the history read.';
          this.createMessageKind = 'warning';
        }
        if (isHttpStatus(error, 401)) this.sessionError = 'This browser booking session expired or its cookie was lost. Past reservations may no longer be accessible.';
        this.changeDetector.markForCheck();
      },
    });
  }

  private reconcileUncertainMutationsFromLoadedPage(): void {
    const request = this.uncertainCreate;
    if (request && this.uncertainCreateOwnerGeneration === this.ownerGeneration) {
      const match = this.findMatchingCreate(request, this.authoritativeHistory);
      if (match?.status === 'CONFIRMED') {
        this.uncertainCreate = null;
        this.uncertainCreateOwnerGeneration = null;
        this.createMessage = 'A matching reservation is confirmed in your history. It may have existed before this attempt.';
        this.createMessageKind = 'success';
        if (request.chargerId === this.selectedChargerId) this.retryAvailability();
      } else if (match?.status === 'CANCELLED') {
        this.createMessage = 'A matching reservation is cancelled, so there is no active booking to confirm. The original request outcome remains unknown.';
        this.createMessageKind = 'warning';
      }
    }
    if (this.uncertainCancelId && this.uncertainCancelOwnerGeneration === this.ownerGeneration) {
      const reservation = this.authoritativeHistory.find((item) => item.id === this.uncertainCancelId);
      if (reservation?.status === 'CANCELLED') {
        this.uncertainCancelId = null;
        this.uncertainCancelOwnerGeneration = null;
        this.cancelUncertain = false;
        this.cancelMessage = 'Cancellation is confirmed by your reservation history.';
        if (reservation.chargerId === this.selectedChargerId) this.retryAvailability();
      } else if (reservation?.status === 'CONFIRMED') {
        this.cancelUncertain = true;
        this.cancelMessage = 'History still shows this reservation as confirmed. The cancellation result remains unknown; acknowledge before trying to cancel again.';
      }
    }
  }

  private handleCreateError(error: unknown, request: CreateReservationRequest, ownerGeneration: number): void {
    if (ownerGeneration !== this.ownerGeneration) return;
    this.invalidateHistoryReadsForMutation();
    this.createPending = false;
    if (isUncertainMutationOutcome(error)) {
      this.uncertainCreate = request;
      this.uncertainCreateOwnerGeneration = ownerGeneration;
      this.createMessage = 'Booking result unknown — check My Reservations before retrying. The request was not sent again.';
      this.createMessageKind = 'warning';
      this.loadHistory(true);
      return;
    }
    if (isHttpStatus(error, 409)) {
      this.createMessage = 'This charger interval was just taken. Your selected time is unchanged; availability is refreshing.';
      this.createMessageKind = 'warning';
      this.retryAvailability();
      this.loadHistory(true);
      return;
    }
    if (isHttpStatus(error, 401)) {
      this.createMessage = 'The booking session expired or was lost. This booking was not confirmed.';
      this.createMessageKind = 'error';
      return;
    }
    if (error instanceof MutationNotSentError) {
      this.createMessage = 'The booking session could not be established, so this reservation request was not sent.';
      this.createMessageKind = 'error';
      return;
    }
    if (isHttpStatus(error, 403)) {
      this.createMessage = 'The request could not be verified. Refresh the page and try again; no automatic retry was made.';
      this.createMessageKind = 'error';
      return;
    }
    if (isHttpStatus(error, 429)) {
      this.createMessage = 'This anonymous session has reached its reservation limit. Cancel an upcoming reservation or try later.';
      this.createMessageKind = 'error';
      return;
    }
    this.createMessage = this.problemMessage(error, 'The reservation was not confirmed. Check My Reservations before choosing whether to retry.');
    this.createMessageKind = 'error';
    if (isHttpStatus(error, 503)) this.createMessage += ' The booking service is temporarily unavailable; retry manually after checking your history.';
  }

  private rememberConfirmedReservation(reservation: Reservation): void {
    this.localMutationRecords.set(reservation.id, reservation);
    this.rebuildVisibleHistory();
  }

  private findMatchingCreate(request: CreateReservationRequest, records: readonly Reservation[]): Reservation | undefined {
    const startAt = Date.parse(request.startAt);
    const endAt = startAt + request.durationHours * 60 * 60 * 1000;
    const matching = records.filter((item) => item.chargerId === request.chargerId
      && Date.parse(item.startAt) === startAt && Date.parse(item.endAt) === endAt);
    return matching.find((item) => item.status === 'CONFIRMED')
      ?? matching.find((item) => item.status === 'CANCELLED');
  }

  private invalidateHistoryReadsForMutation(): void {
    this.mutationGeneration++;
    this.historyRequestId++;
    this.historyRequest.unsubscribe();
    if (this.historyState === 'loading') this.historyState = 'idle';
  }

  private invalidateCurrentOwner(): void {
    const lostOwnerGeneration = this.ownerGeneration;
    if (this.activeCreateMutation?.ownerGeneration === lostOwnerGeneration) {
      this.uncertainCreate = this.activeCreateMutation.request;
      this.uncertainCreateOwnerGeneration = lostOwnerGeneration;
      this.createMessage = 'The booking result is unknown because this browser session changed while the request was pending. Acknowledge the unresolved result before another booking.';
      this.createMessageKind = 'warning';
    }
    if (this.activeCancelMutation?.ownerGeneration === lostOwnerGeneration) {
      this.uncertainCancelId = this.activeCancelMutation.reservationId;
      this.uncertainCancelOwnerGeneration = lostOwnerGeneration;
      this.cancelUncertain = true;
      this.cancelMessage = 'The cancellation result is unknown because this browser session changed while the request was pending. Acknowledge before cancelling another reservation.';
    }
    this.activeCreateMutation = null;
    this.activeCancelMutation = null;
    this.ownerGeneration++;
    this.invalidateHistoryReadsForMutation();
    this.clearPrivateHistory();
  }

  private clearPrivateHistory(): void {
    this.authoritativeHistory = [];
    this.localMutationRecords.clear();
    this.historyItems = [];
    this.historyState = 'idle';
    this.historyError = null;
    this.historyPage = 0;
    this.historyTotalPages = 0;
    this.historyTotal = 0;
    this.historyLoadedOnce = false;
    this.createPending = false;
    this.cancelPendingId = null;
    this.cancelTarget = null;
    this.savedButHistoryStale = false;
    if (this.uncertainCreate !== null) {
      this.createMessage = 'A previous booking result is unresolved and belongs to an earlier browser session. It cannot be checked under this identity; acknowledge before booking again.';
      this.createMessageKind = 'warning';
    } else {
      this.createMessage = null;
      this.createMessageKind = null;
    }
    if (this.uncertainCancelId !== null) {
      this.cancelUncertain = true;
      this.cancelMessage = 'A previous cancellation result is unresolved and belongs to an earlier browser session. It cannot be checked under this identity; acknowledge before cancelling again.';
    } else {
      this.cancelUncertain = false;
      this.cancelMessage = null;
    }
  }

  private rebuildVisibleHistory(): void {
    this.historyItems = this.mergeReservations(this.authoritativeHistory, [...this.localMutationRecords.values()]);
  }

  private mergeReservations(existing: readonly Reservation[], incoming: readonly Reservation[]): Reservation[] {
    const byId = new Map(existing.map((reservation) => [reservation.id, reservation]));
    for (const reservation of incoming) byId.set(reservation.id, reservation);
    return [...byId.values()].sort((left, right) => Date.parse(left.startAt) - Date.parse(right.startAt) || left.id.localeCompare(right.id));
  }

  private isOwnInterval(startAt: string, endAt: string): boolean {
    return this.historyState === 'ready' && this.historyItems.some((reservation) => reservation.status === 'CONFIRMED'
      && reservation.chargerId === this.selectedChargerId
      && Date.parse(reservation.startAt) === Date.parse(startAt) && Date.parse(reservation.endAt) === Date.parse(endAt));
  }

  private problemMessage(error: unknown, fallback: string): string {
    if (error instanceof HttpErrorResponse && typeof error.error === 'object' && error.error !== null
        && 'detail' in error.error && typeof error.error.detail === 'string') return error.error.detail;
    return fallback;
  }
}
