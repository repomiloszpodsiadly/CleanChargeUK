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

@Injectable({ providedIn: 'root' })
export class SessionService {
  private readonly http = inject(HttpClient);
  private readonly stateSubject = new BehaviorSubject<SessionState>('idle');
  private inFlight$: Observable<void> | null = null;
  private lastError: unknown = null;
  expiresAt: string | null = null;

  readonly state$ = this.stateSubject.asObservable();

  get state(): SessionState {
    return this.stateSubject.value;
  }

  bootstrap(): Observable<void> {
    if (this.state === 'ready') return of(undefined);
    if (this.inFlight$ !== null) return this.inFlight$;

    this.lastError = null;
    this.expiresAt = null;
    this.stateSubject.next('loading');
    const request$ = this.http.get<void>('/api/v1/session/csrf').pipe(
      switchMap(() => this.http.post<SessionBootstrapResponse>('/api/v1/session', {})),
      tap((response) => {
        if (!response || typeof response.expiresAt !== 'string' || !Number.isFinite(Date.parse(response.expiresAt))) {
          throw new Error('The booking session response is invalid.');
        }
        this.expiresAt = response.expiresAt;
        this.stateSubject.next('ready');
      }),
      map(() => undefined),
      catchError((error: unknown) => {
        this.lastError = error;
        this.stateSubject.next('error');
        return throwError(() => error);
      }),
      finalize(() => { this.inFlight$ = null; }),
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

  markExpired(): void {
    if (this.state === 'ready') {
      this.lastError = new SessionUnavailableError('expired');
      this.expiresAt = null;
      this.stateSubject.next('expired');
    }
  }
}
