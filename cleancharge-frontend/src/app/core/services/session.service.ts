import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { BehaviorSubject, Observable, catchError, finalize, map, of, shareReplay, switchMap, tap, throwError } from 'rxjs';

interface SessionBootstrapResponse {
  expiresAt: string;
}

export type SessionState = 'idle' | 'loading' | 'ready' | 'error' | 'expired';

export class SessionUnavailableError extends Error {
  constructor(readonly sessionState: 'error' | 'expired') {
    super(sessionState === 'expired' ? 'The anonymous booking session has expired.' : 'The anonymous booking session is unavailable.');
  }
}

class SessionBootstrapSupersededError extends Error {
  constructor() {
    super('The booking session bootstrap was superseded by a newer session lifecycle.');
  }
}

@Injectable({ providedIn: 'root' })
export class SessionService {
  private readonly http = inject(HttpClient);
  private readonly stateSubject = new BehaviorSubject<SessionState>('idle');
  private inFlight$: Observable<void> | null = null;
  private lastError: unknown = null;
  private lifecycleGeneration = 0;
  private bootstrapAttemptId = 0;
  expiresAt: string | null = null;

  readonly state$ = this.stateSubject.asObservable();

  get state(): SessionState {
    return this.stateSubject.value;
  }

  /** Opaque client-side lifecycle marker; it is never a server token or identity secret. */
  get generation(): number {
    return this.lifecycleGeneration;
  }

  bootstrap(): Observable<void> {
    if (this.state === 'ready') return of(undefined);
    if (this.inFlight$ !== null) return this.inFlight$;

    this.lastError = null;
    this.expiresAt = null;
    const attemptId = ++this.bootstrapAttemptId;
    this.stateSubject.next('loading');
    const request$ = this.http.get<void>('/api/v1/session/csrf').pipe(
      switchMap(() => this.http.post<SessionBootstrapResponse>('/api/v1/session', {})),
      tap((response) => {
        if (attemptId !== this.bootstrapAttemptId) throw new SessionBootstrapSupersededError();
        if (!response || typeof response.expiresAt !== 'string' || !Number.isFinite(Date.parse(response.expiresAt))) {
          throw new Error('The booking session response is invalid.');
        }
        this.expiresAt = response.expiresAt;
        this.lifecycleGeneration++;
        this.stateSubject.next('ready');
      }),
      map(() => undefined),
      catchError((error: unknown) => {
        if (attemptId === this.bootstrapAttemptId && this.state === 'loading') {
          this.lastError = error;
          this.stateSubject.next('error');
        }
        return throwError(() => error);
      }),
      finalize(() => {
        if (attemptId === this.bootstrapAttemptId) this.inFlight$ = null;
      }),
      shareReplay({ bufferSize: 1, refCount: false }),
    );
    this.inFlight$ = request$;
    return request$;
  }

  ensureSession(): Observable<void> {
    if (this.state === 'ready') return of(undefined);
    if (this.inFlight$ !== null) return this.inFlight$;
    if (this.state === 'idle') return this.bootstrap();
    const unavailableState = this.state === 'expired' ? 'expired' : 'error';
    return throwError(() => this.lastError ?? new SessionUnavailableError(unavailableState));
  }

  retryBootstrap(): Observable<void> {
    if (this.state === 'error') return this.bootstrap();
    return this.ensureSession();
  }

  recoverExpiredSession(): Observable<void> {
    if (this.state !== 'expired') return this.ensureSession();
    this.stateSubject.next('idle');
    this.lastError = null;
    this.expiresAt = null;
    return this.bootstrap();
  }

  markExpired(expectedGeneration: number): void {
    if (expectedGeneration !== this.lifecycleGeneration || this.state !== 'ready') return;
    this.lifecycleGeneration++;
    this.bootstrapAttemptId++;
    this.inFlight$ = null;
    this.lastError = new SessionUnavailableError('expired');
    this.expiresAt = null;
    this.stateSubject.next('expired');
  }
}
