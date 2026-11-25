const MAX_REQUEST_BYTES = 256 * 1024;
const MAX_RESPONSE_BYTES = 512 * 1024;
const UPSTREAM_TIMEOUT_MS = 90_000;
const ALLOWED_METHODS = new Set(['GET', 'HEAD', 'POST', 'PUT', 'PATCH', 'DELETE']);
const REQUEST_HEADERS = new Set([
  'accept', 'accept-language', 'authorization', 'content-type', 'cookie',
  'if-match', 'if-modified-since', 'if-none-match', 'if-unmodified-since',
  'range', 'x-trace-id',
]);
const RESPONSE_HEADERS = new Set([
  'accept-ranges', 'content-language', 'content-range', 'content-type',
  'etag', 'last-modified', 'retry-after', 'x-trace-id',
]);

function problem(status, title, detail) {
  return new Response(JSON.stringify({
    type: 'about:blank',
    title,
    status,
    detail,
  }), {
    status,
    headers: {
      'content-type': 'application/problem+json',
      'cache-control': 'no-store',
    },
  });
}

function backendOrigin(value) {
  if (!value) throw new Error('missing origin');
  const url = new URL(value);
  if (url.protocol !== 'https:' || url.username || url.password || url.search || url.hash
      || (url.pathname !== '/' && url.pathname !== '')) {
    throw new Error('invalid origin');
  }
  return url.origin;
}

function upstreamUrl(requestUrl, origin) {
  const rawPath = requestUrl.slice(requestUrl.indexOf('://') + 3).replace(/^[^/]+/, '').split(/[?#]/, 1)[0];
  if (!rawPath.startsWith('/api/') || rawPath.includes('\\') || rawPath.includes('//')) {
    throw new Error('invalid path');
  }
  for (const segment of rawPath.slice(5).split('/')) {
    let decoded;
    try {
      decoded = decodeURIComponent(segment);
    } catch {
      throw new Error('invalid encoding');
    }
    if (!segment || decoded === '.' || decoded === '..' || /[\\/\u0000-\u001f]/.test(decoded)
        || /%(?:2f|5c|2e)/i.test(decoded)) {
      throw new Error('invalid path segment');
    }
  }
  const queryIndex = requestUrl.indexOf('?');
  const query = queryIndex < 0 ? '' : requestUrl.slice(queryIndex);
  return `${origin}${rawPath.slice(4)}${query}`;
}

async function readBounded(stream, limit) {
  if (!stream) return new Uint8Array();
  const reader = stream.getReader();
  const chunks = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > limit) {
        await reader.cancel();
        throw new RangeError('body too large');
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  const body = new Uint8Array(size);
  let offset = 0;
  for (const chunk of chunks) {
    body.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return body;
}

function copyRequestHeaders(source) {
  const headers = new Headers();
  for (const [name, value] of source) {
    if (REQUEST_HEADERS.has(name.toLowerCase())) headers.append(name, value);
  }
  return headers;
}

function copyResponseHeaders(source) {
  const headers = new Headers({ 'cache-control': 'no-store' });
  for (const [name, value] of source) {
    const lower = name.toLowerCase();
    if (RESPONSE_HEADERS.has(lower)) headers.set(name, value);
  }
  const cookies = source.getSetCookie?.() ?? [];
  for (const cookie of cookies) headers.append('set-cookie', cookie);
  return headers;
}

async function handleRequest({ request, env }) {
  if (!ALLOWED_METHODS.has(request.method)) {
    const response = problem(405, 'Method not allowed', 'This HTTP method is not supported.');
    response.headers.set('allow', [...ALLOWED_METHODS].join(', '));
    return response;
  }

  let origin;
  try {
    origin = backendOrigin(env.BACKEND_ORIGIN);
  } catch {
    return problem(503, 'Service unavailable', 'The API service is not configured.');
  }
  let target;
  try {
    target = upstreamUrl(request.url, origin);
  } catch {
    return problem(400, 'Invalid request', 'The API path is not valid.');
  }

  const declaredLength = request.headers.get('content-length');
  if (declaredLength && (!/^\d+$/.test(declaredLength) || Number(declaredLength) > MAX_REQUEST_BYTES)) {
    return problem(413, 'Content too large', 'The request body exceeds the allowed size.');
  }

  let body;
  try {
    if (request.method === 'GET' || request.method === 'HEAD') {
      if (request.body) return problem(400, 'Invalid request', 'This method cannot include a body.');
      body = undefined;
    } else {
      const bytes = await readBounded(request.body, MAX_REQUEST_BYTES);
      body = bytes.byteLength ? bytes : undefined;
    }
  } catch (error) {
    if (error instanceof RangeError) {
      return problem(413, 'Content too large', 'The request body exceeds the allowed size.');
    }
    return problem(400, 'Invalid request', 'The request body could not be read.');
  }

  let upstream;
  try {
    upstream = await fetch(target, {
      method: request.method,
      headers: copyRequestHeaders(request.headers),
      body,
      redirect: 'manual',
      signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
    });
  } catch (error) {
    if (error?.name === 'TimeoutError' || error?.name === 'AbortError') {
      return problem(504, 'Gateway timeout', 'The API service did not respond in time.');
    }
    return problem(503, 'Service unavailable', 'The API service could not be reached.');
  }

  const headers = copyResponseHeaders(upstream.headers);
  if (upstream.status >= 300 && upstream.status < 400) {
    const location = upstream.headers.get('location');
    if (!location) return problem(502, 'Bad gateway', 'The API service returned an invalid redirect.');
    let redirect;
    try {
      redirect = new URL(location, target);
    } catch {
      return problem(502, 'Bad gateway', 'The API service returned an invalid redirect.');
    }
    if (redirect.origin !== origin || !redirect.pathname.startsWith('/v1/')) {
      return problem(502, 'Bad gateway', 'The API service returned an unsafe redirect.');
    }
    headers.set('location', `/api${redirect.pathname}${redirect.search}${redirect.hash}`);
  }

  if (upstream.status === 204 || upstream.status === 304 || request.method === 'HEAD') {
    return new Response(null, { status: upstream.status, headers });
  }

  const contentType = upstream.headers.get('content-type') ?? '';
  if (!/^application\/(?:[a-z0-9.+-]+\+)?json\b/i.test(contentType)) {
    return problem(502, 'Bad gateway', 'The API service returned an invalid response.');
  }

  let responseBody;
  try {
    responseBody = await readBounded(upstream.body, MAX_RESPONSE_BYTES);
    JSON.parse(new TextDecoder().decode(responseBody));
  } catch {
    return problem(502, 'Bad gateway', 'The API service returned an invalid response.');
  }
  return new Response(responseBody, { status: upstream.status, headers });
}

export async function onRequest(context) {
  try {
    return await handleRequest(context);
  } catch {
    return problem(502, 'Bad gateway', 'The API service could not process this request.');
  }
}
