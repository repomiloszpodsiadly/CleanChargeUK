import { createOnRequest } from '../src/proxy/pages-api-proxy.js';

const onRequest = createOnRequest(async (target, init) => {
  const url = new URL(target);
  const headers = new Headers({
    'content-type': url.pathname === '/api/v1/error'
      ? 'application/problem+json'
      : 'application/json',
    'x-trace-id': url.pathname === '/api/v1/error'
      ? 'workers-problem-1234'
      : 'workers-trace-1234',
  });

  if (url.pathname !== '/api/v1/error') {
    headers.append('set-cookie',
      'session=one; Expires=Wed, 21 Oct 2037 07:28:00 GMT; Path=/; Secure; HttpOnly; SameSite=Lax');
    headers.append('set-cookie',
      'refresh=two; Max-Age=900; Path=/api; Secure; HttpOnly; SameSite=Strict');
  }

  const body = url.pathname === '/api/v1/error'
    ? {
        type: 'urn:cleancharge:problem:invalid_request',
        title: 'Invalid request',
        status: 422,
        detail: 'The supplied filters are not valid.',
        instance: url.pathname,
        code: 'INVALID_REQUEST',
        traceId: 'workers-problem-1234',
      }
    : {
        ok: true,
        method: init.method,
        path: url.pathname,
        query: url.search,
        traceId: init.headers.get('x-trace-id'),
      };

  return new Response(JSON.stringify(body), {
    status: url.pathname === '/api/v1/error' ? 422 : 200,
    headers,
  });
});

export default {
  fetch(request, env) {
    return onRequest({ request, env });
  },
};
