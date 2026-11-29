import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideHttpClient, withInterceptorsFromDi, withXsrfConfiguration } from '@angular/common/http';
import { provideRouter } from '@angular/router';

import { routes } from './app.routes';

const xsrfCookieName = typeof window !== 'undefined' && window.location.protocol === 'https:'
  ? '__Host-XSRF-TOKEN'
  : 'XSRF-TOKEN';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes),
    provideHttpClient(withInterceptorsFromDi(), withXsrfConfiguration({ cookieName: xsrfCookieName, headerName: 'X-XSRF-TOKEN' })),
  ],
};
