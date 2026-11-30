import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { afterEach, test } from 'node:test';
import { convertV4MiniflareOptions, Miniflare } from 'miniflare';
import { onRequest } from '../functions/api/[[path]].js';
import { fileURLToPath } from 'node:url';

const originalFetch = globalThis.fetch;
const env = { BACKEND_ORIGIN: 'https://backend.example' };

afterEach(() => {
  globalThis.fetch = originalFetch;
});

function request(path = '/api/v1/energy/regions', init) {
  return new Request(`https://frontend.example${path}`, init);
}

async function assertProblem(response, status, code, expectedPath = '/api/v1/energy/regions') {
  assert.equal(response.status, status);
  assert.equal(response.headers.get('content-type'), 'application/problem+json');
  assert.equal(response.headers.get('cache-control'), 'no-store');
  const body = await response.json();
  assert.equal(body.status, status);
  assert.equal(body.code, code);
  assert.equal(body.instance, expectedPath);
  assert.match(body.type, /^urn:cleancharge:problem:/);
  assert.equal(body.traceId, response.headers.get('x-trace-id'));
  assert.match(body.traceId, /^[A-Za-z0-9-]{8,64}$/);
  assert.equal(Object.hasOwn(body, 'errorCode'), false);
  return body;
}

test('preserves canonical API path, query, method, body and explicit headers', async () => {
  let upstreamRequest;
  globalThis.fetch = async (url, init) => {
    upstreamRequest = { url, init };
    return Response.json({ ok: true }, { status: 201 });
  };
  const traceId = 'client-trace-1234';
  const response = await onRequest({
    request: request('/api/v1/items?name=a%20b&x=1', {
      method: 'POST',
      headers: {
        'content-type': 'application/json', authorization: 'Bearer test', 'x-forwarded-for': 'attacker',
        origin: 'https://frontend.example', referer: 'https://frontend.example/form',
        'x-csrf-token': 'csrf-token', 'x-xsrf-token': 'xsrf-token', 'x-trace-id': traceId,
      },
      body: '{"value":1}',
    }),
    env,
  });
  assert.equal(upstreamRequest.url, 'https://backend.example/api/v1/items?name=a%20b&x=1');
  assert.equal(upstreamRequest.init.method, 'POST');
  assert.equal(upstreamRequest.init.redirect, 'manual');
  assert.equal(new TextDecoder().decode(upstreamRequest.init.body), '{"value":1}');
  assert.equal(upstreamRequest.init.headers.get('authorization'), 'Bearer test');
  assert.equal(upstreamRequest.init.headers.has('x-forwarded-for'), false);
  assert.equal(upstreamRequest.init.headers.get('origin'), 'https://frontend.example');
  assert.equal(upstreamRequest.init.headers.get('referer'), 'https://frontend.example/form');
  assert.equal(upstreamRequest.init.headers.get('x-csrf-token'), 'csrf-token');
  assert.equal(upstreamRequest.init.headers.get('x-xsrf-token'), 'xsrf-token');
  assert.equal(upstreamRequest.init.headers.get('x-trace-id'), traceId);
  assert.equal(response.status, 201);
  assert.equal(response.headers.get('x-trace-id'), traceId);
});

test('forwards the secure host-only booking and CSRF cookie contract unchanged', async () => {
  let upstreamRequest;
  globalThis.fetch = async (url, init) => {
    upstreamRequest = { url, init };
    return new Response(JSON.stringify({ expiresAt: '2030-01-01T00:00:00Z' }), {
      status: 200,
      headers: [
        ['content-type', 'application/json'],
        ['set-cookie', '__Host-CCUK_SESSION=opaque; Path=/; Secure; HttpOnly; SameSite=Lax'],
        ['set-cookie', '__Host-XSRF-TOKEN=csrf; Path=/; Secure; SameSite=Lax'],
      ],
    });
  };
  const response = await onRequest({ request: request('/api/v1/session', {
    method: 'POST',
    headers: {
      cookie: '__Host-XSRF-TOKEN=csrf',
      origin: 'https://frontend.example',
      'content-type': 'application/json',
      'x-xsrf-token': 'csrf',
    },
    body: '{}',
  }), env });
  assert.equal(upstreamRequest.init.headers.get('cookie'), '__Host-XSRF-TOKEN=csrf');
  assert.deepEqual(response.headers.getSetCookie(), [
    '__Host-CCUK_SESSION=opaque; Path=/; Secure; HttpOnly; SameSite=Lax',
    '__Host-XSRF-TOKEN=csrf; Path=/; Secure; SameSite=Lax',
  ]);
});

test('forwards owner-scoped reservation DELETE and preserves its empty private 204 response', async () => {
  let upstreamRequest;
  globalThis.fetch = async (url, init) => {
    upstreamRequest = { url, init };
    return new Response(null, {
      status: 204,
      headers: { 'cache-control': 'no-store', 'x-trace-id': 'delete-trace-1234' },
    });
  };
  const response = await onRequest({
    request: request('/api/v1/reservations/1f0b4d36-927c-43c6-bd49-5810349509f7', {
      method: 'DELETE',
      headers: {
        cookie: '__Host-CCUK_SESSION=session; __Host-XSRF-TOKEN=csrf',
        origin: 'https://frontend.example',
        'x-xsrf-token': 'csrf',
      },
    }),
    env,
  });

  assert.equal(upstreamRequest.url, 'https://backend.example/api/v1/reservations/1f0b4d36-927c-43c6-bd49-5810349509f7');
  assert.equal(upstreamRequest.init.method, 'DELETE');
  assert.equal(upstreamRequest.init.headers.get('cookie'), '__Host-CCUK_SESSION=session; __Host-XSRF-TOKEN=csrf');
  assert.equal(upstreamRequest.init.headers.get('origin'), 'https://frontend.example');
  assert.equal(upstreamRequest.init.headers.get('x-xsrf-token'), 'csrf');
  assert.equal(upstreamRequest.init.body, undefined);
  assert.equal(response.status, 204);
  assert.equal(response.headers.get('cache-control'), 'no-store');
  assert.equal(response.headers.get('x-trace-id'), 'delete-trace-1234');
  assert.equal(await response.text(), '');
});

test('passes valid canonical Problem Details and preserves multiple cookies and trace ID', async () => {
  const traceId = 'upstream-trace-1234';
  globalThis.fetch = async () => new Response(JSON.stringify({
    type: 'urn:cleancharge:problem:invalid_request',
    title: 'Invalid',
    status: 422,
    detail: 'The request contains invalid values.',
    instance: '/api/v1/energy/regions',
    code: 'INVALID_REQUEST',
    traceId,
  }), {
    status: 422,
    headers: [
      ['content-type', 'application/problem+json'],
      ['x-trace-id', traceId],
      ['set-cookie', 'a=1; Path=/; HttpOnly'],
      ['set-cookie', 'b=2; Path=/; Secure'],
    ],
  });
  const response = await onRequest({ request: request(), env });
  const body = await assertProblem(response, 422, 'INVALID_REQUEST');
  assert.equal(body.traceId, traceId);
  assert.deepEqual(response.headers.getSetCookie(), ['a=1; Path=/; HttpOnly', 'b=2; Path=/; Secure']);
});

test('preserves booking authentication and conflict statuses without retrying writes', async () => {
  for (const status of [401, 403, 409]) {
    let calls = 0;
    const traceId = `booking-proxy-${status}`;
    globalThis.fetch = async () => {
      calls++;
      return new Response(JSON.stringify({
        type: `urn:cleancharge:problem:booking_${status}`,
        title: 'Booking request failed',
        status,
        detail: 'The booking request was not accepted.',
        instance: '/api/v1/reservations',
        code: status === 409 ? 'RESERVATION_CONFLICT' : 'ACCESS_DENIED',
        traceId,
      }), {
        status,
        headers: { 'content-type': 'application/problem+json', 'x-trace-id': traceId },
      });
    };

    const response = await onRequest({
      request: request('/api/v1/reservations', {
        method: 'POST',
        headers: { 'content-type': 'application/json', 'x-trace-id': traceId },
        body: '{"chargerId":"demo-london-01","startAt":"2030-01-01T14:15:00Z","durationHours":2}',
      }),
      env,
    });
    assert.equal(response.status, status);
    assert.equal(response.headers.get('cache-control'), 'no-store');
    assert.equal(response.headers.get('x-trace-id'), traceId);
    const body = await response.json();
    assert.equal(body.status, status);
    assert.equal(body.instance, '/api/v1/reservations');
    assert.equal(body.traceId, traceId);
    assert.equal(Object.hasOwn(body, 'errorCode'), false);
    assert.equal(calls, 1, `POST with upstream ${status} must not be retried`);
  }
});

test('proxy-generated errors use canonical correlated Problem Details', async () => {
  globalThis.fetch = async () => { throw new TypeError('private upstream host and credentials'); };
  const traceId = 'request-trace-1234';
  const response = await onRequest({
    request: request('/api/v1/energy/regions?secret=do-not-echo', { headers: { 'x-trace-id': traceId } }),
    env,
  });
  const body = await assertProblem(response, 503, 'SERVICE_UNAVAILABLE');
  assert.equal(body.traceId, traceId);
  assert.equal(body.instance, '/api/v1/energy/regions');
  assert.doesNotMatch(JSON.stringify(body), /private|credentials|backend\.example|do-not-echo/);

  const missingOrigin = await onRequest({ request: request(), env: {} });
  await assertProblem(missingOrigin, 503, 'SERVICE_UNAVAILABLE');
  const insecureOrigin = await onRequest({
    request: request(), env: { BACKEND_ORIGIN: 'http://backend.example' },
  });
  await assertProblem(insecureOrigin, 503, 'SERVICE_UNAVAILABLE');
});

test('rejects encoded or malformed paths after URL normalization, while preserving encoded queries', async () => {
  globalThis.fetch = async () => assert.fail('upstream must not be called');
  await assertProblem(
    await onRequest({ request: request('/api/v1/energy/regions', { method: 'OPTIONS' }), env }),
    405, 'METHOD_NOT_ALLOWED',
  );

  const normalizedTraversal = request('/api/%2e%2e/admin');
  assert.equal(new URL(normalizedTraversal.url).pathname, '/admin');
  await assertProblem(await onRequest({ request: normalizedTraversal, env }), 400, 'INVALID_REQUEST', '/api');

  for (const path of [
    '/api/v1%2fadmin',
    '/api/v1%252fadmin',
    '/api/v1/%252e%252e/admin',
    '/api/v1/%zz',
    '/api/v1//admin',
    '/api/v1/region:one',
  ]) {
    await assertProblem(await onRequest({ request: request(path), env }), 400, 'INVALID_REQUEST', '/api');
  }

  let upstreamUrl;
  globalThis.fetch = async url => {
    upstreamUrl = url;
    return Response.json({ ok: true });
  };
  await onRequest({
    request: request('/api/v1/items?slash=%2F&dot=%2E%2E&nested=%252f'),
    env,
  });
  assert.equal(upstreamUrl, 'https://backend.example/api/v1/items?slash=%2F&dot=%2E%2E&nested=%252f');
});

test('rejects oversized request bodies', async () => {
  globalThis.fetch = async () => assert.fail('upstream must not be called');
  const body = 'x'.repeat(256 * 1024 + 1);
  const response = await onRequest({ request: request('/api/v1/items', { method: 'POST', body }), env });
  await assertProblem(response, 413, 'CONTENT_TOO_LARGE', '/api/v1/items');
});

test('preserves only same-origin redirects to canonical API paths', async () => {
  let requestedUrl;
  globalThis.fetch = async url => {
    requestedUrl = url;
    return new Response(null, {
      status: 307,
      headers: { location: 'https://backend.example/api/v1/energy/regions?cursor=a%20b' },
    });
  };
  const response = await onRequest({ request: request(), env });
  assert.equal(requestedUrl, 'https://backend.example/api/v1/energy/regions');
  assert.equal(response.status, 307);
  assert.equal(response.headers.get('location'), '/api/v1/energy/regions?cursor=a%20b');
  assert.equal(await response.text(), '');

  globalThis.fetch = async () => new Response(null, { status: 302, headers: { location: 'https://evil.example/' } });
  const external = await onRequest({ request: request(), env });
  const externalProblem = await assertProblem(external, 502, 'BAD_GATEWAY');
  assert.doesNotMatch(JSON.stringify(externalProblem), /evil\.example/);

  globalThis.fetch = async () => new Response(null, { status: 302, headers: { location: 'https://backend.example/admin' } });
  await assertProblem(await onRequest({ request: request(), env }), 502, 'BAD_GATEWAY');

  for (const location of [
    '/api/v1/%252fadmin',
    '/api/v1/%252e%252e/admin',
    '/api/v1/%zz',
    'https://user@backend.example/api/v1/items',
  ]) {
    globalThis.fetch = async () => new Response(null, { status: 302, headers: { location } });
    await assertProblem(await onRequest({ request: request(), env }), 502, 'BAD_GATEWAY');
  }
});

test('handles HEAD, 204 and 304 without JSON body or redirect validation', async () => {
  globalThis.fetch = async (_url, init) => {
    assert.equal(init.method, 'HEAD');
    return new Response('must not be read', {
      status: 200,
      headers: { 'content-type': 'text/plain', etag: '"head-tag"', 'retry-after': '3' },
    });
  };
  const head = await onRequest({ request: request('/api/v1/energy/regions', { method: 'HEAD' }), env });
  assert.equal(head.status, 200);
  assert.equal(head.body, null);
  assert.equal(head.headers.get('etag'), '"head-tag"');
  assert.equal(head.headers.get('retry-after'), '3');

  globalThis.fetch = async () => new Response(null, {
    status: 204,
    headers: { 'content-type': 'text/html', etag: '"empty-tag"', 'retry-after': '4' },
  });
  const noContent = await onRequest({ request: request('/api/v1/energy/regions', { method: 'POST' }), env });
  assert.equal(noContent.status, 204);
  assert.equal(noContent.body, null);
  assert.equal(noContent.headers.get('etag'), '"empty-tag"');
  assert.equal(noContent.headers.get('retry-after'), '4');

  globalThis.fetch = async () => new Response(null, {
    status: 304, headers: { etag: '"cached"', 'retry-after': '5', location: 'https://evil.example/' },
  });
  const notModified = await onRequest({ request: request(), env });
  assert.equal(notModified.status, 304);
  assert.equal(notModified.body, null);
  assert.equal(notModified.headers.get('etag'), '"cached"');
  assert.equal(notModified.headers.get('retry-after'), '5');
  assert.equal(notModified.headers.get('location'), null);
});

test('converts HTML and malformed JSON responses to sanitized errors', async () => {
  globalThis.fetch = async () => new Response('<html>starting</html>', { headers: { 'content-type': 'text/html' } });
  const html = await onRequest({ request: request(), env });
  const htmlProblem = await assertProblem(html, 502, 'BAD_GATEWAY');
  assert.doesNotMatch(JSON.stringify(htmlProblem), /starting/);

  globalThis.fetch = async () => new Response('{invalid', { headers: { 'content-type': 'application/json' } });
  await assertProblem(await onRequest({ request: request(), env }), 502, 'BAD_GATEWAY');

  const masqueradingProblem = {
    type: 'about:blank', title: 'Upstream failure', status: 503,
    detail: 'private upstream detail', instance: '/api/v1/items', code: 'UNAVAILABLE', traceId: 'a'.repeat(32),
  };
  globalThis.fetch = async () => new Response(JSON.stringify(masqueradingProblem), {
    headers: { 'content-type': 'application/problem+json' },
  });
  const problemTypedSuccess = await onRequest({ request: request(), env });
  const problemTypedBody = await assertProblem(problemTypedSuccess, 502, 'BAD_GATEWAY');
  assert.doesNotMatch(JSON.stringify(problemTypedBody), /private upstream detail/);

  globalThis.fetch = async () => new Response(JSON.stringify(masqueradingProblem), {
    headers: { 'content-type': 'application/json' },
  });
  await assertProblem(await onRequest({ request: request(), env }), 502, 'BAD_GATEWAY');
});

test('maps fetch and response-body timeouts to sanitized 504 errors', async () => {
  globalThis.fetch = async () => { throw Object.assign(new Error('private fetch detail'), { name: 'TimeoutError' }); };
  const fetchTimeout = await onRequest({ request: request(), env });
  const fetchProblem = await assertProblem(fetchTimeout, 504, 'GATEWAY_TIMEOUT');
  assert.doesNotMatch(JSON.stringify(fetchProblem), /private fetch detail/);

  globalThis.fetch = async () => new Response(new ReadableStream({
    start(controller) {
      controller.error(Object.assign(new Error('private body timeout'), { name: 'TimeoutError' }));
    },
  }), { headers: { 'content-type': 'application/json' } });
  const bodyTimeout = await onRequest({ request: request(), env });
  const bodyProblem = await assertProblem(bodyTimeout, 504, 'GATEWAY_TIMEOUT');
  assert.doesNotMatch(JSON.stringify(bodyProblem), /private body timeout/);
});

test('enforces response bounds', async () => {
  globalThis.fetch = async () => new Response(JSON.stringify({ ok: true }), {
    headers: { 'content-type': 'application/json', 'content-length': String(512 * 1024 + 1) },
  });
  await assertProblem(await onRequest({ request: request(), env }), 502, 'BAD_GATEWAY');
});

test('runs the production proxy in local workerd and preserves real Workers cookie fields', async () => {
  const miniflare = new Miniflare(convertV4MiniflareOptions({
    name: 'proxy-runtime-test',
    modules: [
      { type: 'ESModule', path: fileURLToPath(new URL('./workers-runtime-entry.mjs', import.meta.url)) },
      { type: 'ESModule', path: fileURLToPath(new URL('../src/proxy/pages-api-proxy.js', import.meta.url)) },
    ],
    modulesRoot: fileURLToPath(new URL('../', import.meta.url)),
    compatibilityDate: '2026-08-06',
    bindings: { BACKEND_ORIGIN: 'https://backend.example' },
  }));
  try {
    const response = await miniflare.dispatchFetch(
      'https://frontend.example/api/v1/items?cursor=a%20b&nested=%252f',
      { headers: { 'x-trace-id': 'runtime-trace-1234' } },
    );
    assert.equal(response.status, 200);
    assert.equal(response.headers.get('cache-control'), 'no-store');
    assert.equal(response.headers.get('x-trace-id'), 'workers-trace-1234');
    assert.deepEqual(response.headers.getSetCookie(), [
      'session=one; Expires=Wed, 21 Oct 2037 07:28:00 GMT; Path=/; Secure; HttpOnly; SameSite=Lax',
      'refresh=two; Max-Age=900; Path=/api; Secure; HttpOnly; SameSite=Strict',
    ]);
    assert.deepEqual(await response.json(), {
      ok: true,
      method: 'GET',
      path: '/api/v1/items',
      query: '?cursor=a%20b&nested=%252f',
      traceId: 'runtime-trace-1234',
    });

    const encodedPath = await miniflare.dispatchFetch(
      'https://frontend.example/api/v1/%252fadmin',
    );
    await assertProblem(encodedPath, 400, 'INVALID_REQUEST', '/api');

    const problemResponse = await miniflare.dispatchFetch(
      'https://frontend.example/api/v1/error',
      { headers: { 'x-trace-id': 'client-trace-5678' } },
    );
    await assertProblem(problemResponse, 422, 'INVALID_REQUEST', '/api/v1/error');
    assert.equal(problemResponse.headers.get('x-trace-id'), 'workers-problem-1234');
    console.log('Local Workers runtime: Miniflare 5.20261127.0-beta / workerd 1.20261127.1, compatibility date 2026-08-06');
  } finally {
    await miniflare.dispose();
  }
});

test('keeps Functions routing API-only and static headers present', async () => {
  const routesPath = new URL('../public/_routes.json', import.meta.url);
  const routes = JSON.parse(await readFile(fileURLToPath(routesPath), 'utf8'));
  assert.deepEqual(routes.include, ['/api/*']);
  assert.deepEqual(routes.exclude, []);
  const staticHeaders = await readFile(new URL('../public/_headers', import.meta.url), 'utf8');
  assert.match(staticHeaders, /Content-Security-Policy:/);
  assert.match(staticHeaders, /\/index\.html\r?\n\s+Cache-Control: no-store/);
});
