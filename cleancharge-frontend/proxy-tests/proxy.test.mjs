import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { afterEach, test } from 'node:test';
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

test('preserves method, encoded query, request body and allowed headers', async () => {
  let upstreamRequest;
  globalThis.fetch = async (url, init) => {
    upstreamRequest = { url, init };
    return Response.json({ ok: true }, { status: 201 });
  };
  const response = await onRequest({
    request: request('/api/v1/items?name=a%20b&x=1', {
      method: 'POST',
      headers: { 'content-type': 'application/json', authorization: 'Bearer test', 'x-forwarded-for': 'attacker' },
      body: '{"value":1}',
    }),
    env,
  });
  assert.equal(upstreamRequest.url, 'https://backend.example/v1/items?name=a%20b&x=1');
  assert.equal(upstreamRequest.init.method, 'POST');
  assert.equal(new TextDecoder().decode(upstreamRequest.init.body), '{"value":1}');
  assert.equal(upstreamRequest.init.headers.get('authorization'), 'Bearer test');
  assert.equal(upstreamRequest.init.headers.has('x-forwarded-for'), false);
  assert.equal(response.status, 201);
});

test('passes valid API problem responses and multiple cookies without caching', async () => {
  globalThis.fetch = async () => new Response(JSON.stringify({ status: 422, title: 'Invalid' }), {
    status: 422,
    headers: [
      ['content-type', 'application/problem+json'],
      ['set-cookie', 'a=1; Path=/; HttpOnly'],
      ['set-cookie', 'b=2; Path=/; Secure'],
    ],
  });
  const response = await onRequest({ request: request(), env });
  assert.equal(response.status, 422);
  assert.equal(response.headers.get('cache-control'), 'no-store');
  assert.deepEqual(response.headers.getSetCookie(), ['a=1; Path=/; HttpOnly', 'b=2; Path=/; Secure']);
});

test('rejects unsupported methods and encoded path traversal before fetching', async () => {
  globalThis.fetch = async () => assert.fail('upstream must not be called');
  const wrongMethod = await onRequest({ request: request('/api/v1/energy/regions', { method: 'OPTIONS' }), env });
  assert.equal(wrongMethod.status, 405);
  const traversal = await onRequest({ request: request('/api/%2e%2e/admin'), env });
  assert.equal(traversal.status, 400);
  const encodedSeparator = await onRequest({ request: request('/api/v1%2fadmin'), env });
  assert.equal(encodedSeparator.status, 400);
});

test('rejects oversized request bodies', async () => {
  globalThis.fetch = async () => assert.fail('upstream must not be called');
  const body = 'x'.repeat(256 * 1024 + 1);
  const response = await onRequest({
    request: request('/api/v1/items', { method: 'POST', body }),
    env,
  });
  assert.equal(response.status, 413);
});

test('does not follow or expose cross-origin redirects', async () => {
  globalThis.fetch = async () => new Response(null, { status: 302, headers: { location: 'https://evil.example/' } });
  const response = await onRequest({ request: request(), env });
  assert.equal(response.status, 502);
  assert.doesNotMatch(await response.text(), /evil\.example/);
});

test('converts HTML cold-start and malformed JSON responses to sanitized errors', async () => {
  globalThis.fetch = async () => new Response('<html>starting</html>', { headers: { 'content-type': 'text/html' } });
  const html = await onRequest({ request: request(), env });
  assert.equal(html.status, 502);
  assert.doesNotMatch(await html.text(), /starting/);
  globalThis.fetch = async () => new Response('{invalid', { headers: { 'content-type': 'application/json' } });
  const malformed = await onRequest({ request: request(), env });
  assert.equal(malformed.status, 502);
});

test('returns sanitized service errors and requires an HTTPS origin', async () => {
  globalThis.fetch = async () => { throw new TypeError('secret host and credentials'); };
  const unavailable = await onRequest({ request: request(), env });
  assert.equal(unavailable.status, 503);
  assert.doesNotMatch(await unavailable.text(), /credentials|backend\.example/);
  const misconfigured = await onRequest({ request: request(), env: { BACKEND_ORIGIN: 'http://backend.example' } });
  assert.equal(misconfigured.status, 503);
});

test('returns a bounded timeout problem and invokes Functions only for API routes', async () => {
  globalThis.fetch = async () => { throw Object.assign(new Error('internal timeout detail'), { name: 'TimeoutError' }); };
  const timedOut = await onRequest({ request: request(), env });
  assert.equal(timedOut.status, 504);
  assert.doesNotMatch(await timedOut.text(), /internal timeout detail/);
  const routesPath = new URL('../public/_routes.json', import.meta.url);
  const routes = JSON.parse(await readFile(fileURLToPath(routesPath), 'utf8'));
  assert.deepEqual(routes.include, ['/api/*']);
  assert.deepEqual(routes.exclude, []);
  const staticHeaders = await readFile(new URL('../public/_headers', import.meta.url), 'utf8');
  assert.match(staticHeaders, /Content-Security-Policy:/);
  assert.match(staticHeaders, /\/index\.html\r?\n\s+Cache-Control: no-store/);
});
