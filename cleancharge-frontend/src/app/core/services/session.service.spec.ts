import { provideHttpClient, withXsrfConfiguration } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { SessionService } from './session.service';

describe('SessionService', () => {
  let service: SessionService;
  let http: HttpTestingController;

  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=csrf-fixture; path=/';
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' })),
        provideHttpClientTesting(),
      ],
    });
    service = TestBed.inject(SessionService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    document.cookie = 'XSRF-TOKEN=; Max-Age=0; path=/';
  });

  it('deduplicates CSRF bootstrap and creates one cookie session with Angular XSRF header', async () => {
    const first = firstValueFrom(service.bootstrap());
    const second = firstValueFrom(service.bootstrap());
    const csrf = http.expectOne('/api/v1/session/csrf');
    expect(csrf.request.method).toBe('GET');
    csrf.flush(null, { status: 204, statusText: 'No Content' });

    const bootstrap = http.expectOne('/api/v1/session');
    expect(bootstrap.request.method).toBe('POST');
    expect(bootstrap.request.body).toEqual({});
    expect(bootstrap.request.headers.get('X-XSRF-TOKEN')).toBe('csrf-fixture');
    bootstrap.flush({ expiresAt: '2030-01-31T12:00:00Z' });
    await Promise.all([first, second]);
    expect(service.state).toBe('ready');
    expect(service.expiresAt).toBe('2030-01-31T12:00:00Z');
    expect(service.generation).toBe(1);
    await firstValueFrom(service.ensureSession());
    http.expectNone('/api/v1/session/csrf');
    http.expectNone('/api/v1/session');
  });

  it('does not post when CSRF bootstrap fails and retries only on explicit request', async () => {
    const failed = firstValueFrom(service.bootstrap()).catch((error: unknown) => error);
    http.expectOne('/api/v1/session/csrf').flush('unavailable', { status: 503, statusText: 'Unavailable' });
    await failed;
    expect(service.state).toBe('error');
    expect(service.generation).toBe(0);
    http.expectNone('/api/v1/session');

    const retried = firstValueFrom(service.retryBootstrap());
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/v1/session').flush({ expiresAt: '2030-01-31T12:00:00Z' });
    await retried;
    expect(service.state).toBe('ready');
  });

  it('never silently replaces an expired identity; recovery requires an explicit call', async () => {
    const ready = firstValueFrom(service.bootstrap());
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/v1/session').flush({ expiresAt: '2030-01-31T12:00:00Z' });
    await ready;
    const firstGeneration = service.generation;
    service.markExpired(firstGeneration);
    expect(service.state).toBe('expired');
    expect(service.generation).toBe(firstGeneration + 1);
    expect(service.expiresAt).toBeNull();
    await expect(firstValueFrom(service.ensureSession())).rejects.toThrow('expired');
    http.expectNone('/api/v1/session/csrf');

    const recovered = firstValueFrom(service.recoverExpiredSession());
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/v1/session').flush({ expiresAt: '2030-02-01T12:00:00Z' });
    await recovered;
    expect(service.state).toBe('ready');
    expect(service.generation).toBe(firstGeneration + 2);
    expect(service.expiresAt).toBe('2030-02-01T12:00:00Z');
    service.markExpired(firstGeneration);
    expect(service.state).toBe('ready');
  });

  it('does not let an obsolete expiry response change a replacement ready session', async () => {
    const first = firstValueFrom(service.bootstrap());
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/v1/session').flush({ expiresAt: '2030-01-31T12:00:00Z' });
    await first;
    const oldGeneration = service.generation;
    service.markExpired(oldGeneration);

    const replacement = firstValueFrom(service.recoverExpiredSession());
    http.expectOne('/api/v1/session/csrf').flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/v1/session').flush({ expiresAt: '2030-02-01T12:00:00Z' });
    await replacement;
    const replacementGeneration = service.generation;
    service.markExpired(oldGeneration);

    expect(service.state).toBe('ready');
    expect(service.generation).toBe(replacementGeneration);
  });
});
