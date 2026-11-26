const MAX_REQUEST_BYTES = 256 * 1024;
const MAX_RESPONSE_BYTES = 512 * 1024;
const UPSTREAM_TIMEOUT_MS = 90_000;
const ALLOWED_METHODS = new Set(['GET', 'HEAD', 'POST', 'PUT', 'PATCH', 'DELETE']);
const REDIRECT_STATUSES = new Set([301, 302, 303, 307, 308]);
const VALID_TRACE_ID = /^[A-Za-z0-9-]{8,64}$/;
const REQUEST_HEADERS = new Set([
  'accept', 'accept-language', 'authorization', 'content-type', 'cookie',
  'if-match', 'if-modified-since', 'if-none-match', 'if-unmodified-since',
  'origin', 'range', 'referer', 'x-csrf-token', 'x-trace-id', 'x-xsrf-token',
]);
const RESPONSE_HEADERS = new Set([
  'accept-ranges', 'content-language', 'content-range', 'content-type',
  'etag', 'last-modified', 'retry-after', 'x-trace-id',
]);
const JSON_CONTENT_TYPE = /^application\/(?:[a-z0-9.+-]+\+)?json(?:\s*;|$)/i;
const PROBLEM_CONTENT_TYPE = /^application\/problem\+json(?:\s*;|$)/i;

function traceIdFor(request) {
  const candidate = request.headers.get('x-trace-id');
  return candidate && VALID_TRACE_ID.test(candidate) ? candidate : crypto.randomUUID();
}

function safeApiPath(pathname) {
  if (!pathname.startsWith('/api/') || pathname.includes('\\') || pathname.includes('//')) return false;
  for (const segment of pathname.slice(5).split('/')) {
    let decoded;
    try {
      decoded = decodeURIComponent(segment);
    } catch {
      return false;
    }
    if (!segment || decoded === '.' || decoded === '..' || /[\\/\u0000-\u001f\u007f]/.test(decoded)
        || /%(?:2f|5c|2e)/i.test(segment)) {
      return false;
    }
  }
  return true;
}

function requestPath(request) {
  try {
    const pathname = new URL(request.url).pathname;
    return safeApiPath(pathname) ? pathname : '/api';
  } catch {
    return '/api';
  }
}

function problem(request, traceId, status, code, title, detail) {
  return new Response(JSON.stringify({
    type: 'urn:cleancharge:problem:' + code.toLowerCase(),
    title,
    status,
    detail,
    instance: requestPath(request),
    code,
    traceId,
  }), {
    status,
    headers: {
      'content-type': 'application/problem+json',
      'cache-control': 'no-store',
      'x-trace-id': traceId,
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
  const url = new URL(requestUrl);
  if (!safeApiPath(url.pathname)) throw new Error('invalid API path');
  return origin + url.pathname + url.search;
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
        await reader.cancel().catch(() => {});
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

function copyRequestHeaders(source, traceId) {
  const headers = new Headers();
  for (const [name, value] of source) {
    if (REQUEST_HEADERS.has(name.toLowerCase())) headers.append(name, value);
  }
  headers.set('x-trace-id', traceId);
  return headers;
}

function setCookies(source) {
  if (typeof source.getAll === 'function') return source.getAll('Set-Cookie');
  if (typeof source.getSetCookie === 'function') return source.getSetCookie();
  return [];
}

function copyResponseHeaders(source) {
  const headers = new Headers({ 'cache-control': 'no-store' });
  for (const [name, value] of source) {
    if (RESPONSE_HEADERS.has(name.toLowerCase())) headers.set(name, value);
  }
  for (const cookie of setCookies(source)) headers.append('set-cookie', cookie);
  return headers;
}

function isValidProblem(value, status, expectedInstance) {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    && typeof value.type === 'string' && value.type.length > 0
    && typeof value.title === 'string' && value.title.length > 0
    && value.status === status
    && typeof value.detail === 'string'
    && value.instance === expectedInstance
    && typeof value.code === 'string' && /^[A-Z][A-Z0-9_]{0,63}$/.test(value.code)
    && typeof value.traceId === 'string' && VALID_TRACE_ID.test(value.traceId)
    && !Object.hasOwn(value, 'errorCode');
}

function isErrorPayload(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    && Number.isInteger(value.status) && value.status >= 400 && value.status <= 599
    && typeof value.title === 'string' && typeof value.detail === 'string'
    && (typeof value.code === 'string' || typeof value.traceId === 'string');
}

function redirectLocation(upstream, target, origin, headers) {
  if (upstream.status === 304) return null;
  if (upstream.status < 300 || upstream.status >= 400) return null;
  if (!REDIRECT_STATUSES.has(upstream.status)) return false;

  const location = upstream.headers.get('location');
  if (!location) return false;
  try {
    const redirect = new URL(location, target);
    if (redirect.origin !== origin || redirect.username || redirect.password
        || !safeApiPath(redirect.pathname)) {
      return false;
    }
    headers.set('location', redirect.pathname + redirect.search + redirect.hash);
    return true;
  } catch {
    return false;
  }
}

function isTimeout(error, signal) {
  return signal.aborted || error?.name === 'TimeoutError' || error?.name === 'AbortError';
}

function validTraceId(candidate, fallback) {
  return candidate && VALID_TRACE_ID.test(candidate) ? candidate : fallback;
}

async function handleRequest({ request, env }, traceId, fetchImpl) {
  if (!ALLOWED_METHODS.has(request.method)) {
    const response = problem(request, traceId, 405, 'METHOD_NOT_ALLOWED',
      'Method not allowed', 'This HTTP method is not supported.');
    response.headers.set('allow', [...ALLOWED_METHODS].join(', '));
    return response;
  }

  let origin;
  try {
    origin = backendOrigin(env.BACKEND_ORIGIN);
  } catch {
    return problem(request, traceId, 503, 'SERVICE_UNAVAILABLE',
      'Service unavailable', 'The API service is not configured.');
  }

  let target;
  try {
    target = upstreamUrl(request.url, origin);
  } catch {
    return problem(request, traceId, 400, 'INVALID_REQUEST',
      'Invalid request', 'The API path is not valid.');
  }

  const declaredLength = request.headers.get('content-length');
  if (declaredLength && (!/^\d+$/.test(declaredLength) || Number(declaredLength) > MAX_REQUEST_BYTES)) {
    return problem(request, traceId, 413, 'CONTENT_TOO_LARGE',
      'Content too large', 'The request body exceeds the allowed size.');
  }

  let body;
  try {
    if (request.method === 'GET' || request.method === 'HEAD') {
      if (request.body) {
        return problem(request, traceId, 400, 'INVALID_REQUEST',
          'Invalid request', 'This method cannot include a body.');
      }
    } else {
      const bytes = await readBounded(request.body, MAX_REQUEST_BYTES);
      if (bytes.byteLength) body = bytes;
    }
  } catch (error) {
    if (error instanceof RangeError) {
      return problem(request, traceId, 413, 'CONTENT_TOO_LARGE',
        'Content too large', 'The request body exceeds the allowed size.');
    }
    return problem(request, traceId, 400, 'INVALID_REQUEST',
      'Invalid request', 'The request body could not be read.');
  }

  const timeoutSignal = AbortSignal.timeout(UPSTREAM_TIMEOUT_MS);
  let upstream;
  try {
    const init = {
      method: request.method,
      headers: copyRequestHeaders(request.headers, traceId),
      redirect: 'manual',
      signal: timeoutSignal,
    };
    if (body !== undefined) init.body = body;
    upstream = await fetchImpl(target, init);
  } catch (error) {
    if (isTimeout(error, timeoutSignal)) {
      return problem(request, traceId, 504, 'GATEWAY_TIMEOUT',
        'Gateway timeout', 'The API service did not respond in time.');
    }
    return problem(request, traceId, 503, 'SERVICE_UNAVAILABLE',
      'Service unavailable', 'The API service could not be reached.');
  }

  const headers = copyResponseHeaders(upstream.headers);
  const redirect = redirectLocation(upstream, target, origin, headers);
  if (redirect === false) {
    return problem(request, traceId, 502, 'BAD_GATEWAY',
      'Bad gateway', 'The API service returned an invalid redirect.');
  }
  if (redirect === true) {
    headers.set('x-trace-id', validTraceId(upstream.headers.get('x-trace-id'), traceId));
    return new Response(null, { status: upstream.status, headers });
  }

  if (request.method === 'HEAD' || upstream.status === 204 || upstream.status === 205 || upstream.status === 304) {
    headers.set('x-trace-id', validTraceId(upstream.headers.get('x-trace-id'), traceId));
    return new Response(null, { status: upstream.status, headers });
  }

  const contentType = upstream.headers.get('content-type') ?? '';
  if (!JSON_CONTENT_TYPE.test(contentType)) {
    return problem(request, traceId, 502, 'BAD_GATEWAY',
      'Bad gateway', 'The API service returned an invalid response.');
  }

  const declaredResponseLength = upstream.headers.get('content-length');
  if (declaredResponseLength && (!/^\d+$/.test(declaredResponseLength)
      || Number(declaredResponseLength) > MAX_RESPONSE_BYTES)) {
    return problem(request, traceId, 502, 'BAD_GATEWAY',
      'Bad gateway', 'The API service returned an invalid response.');
  }

  let responseBody;
  let responseValue;
  try {
    responseBody = await readBounded(upstream.body, MAX_RESPONSE_BYTES);
    responseValue = JSON.parse(new TextDecoder().decode(responseBody));
  } catch (error) {
    if (isTimeout(error, timeoutSignal)) {
      return problem(request, traceId, 504, 'GATEWAY_TIMEOUT',
        'Gateway timeout', 'The API service did not finish its response in time.');
    }
    return problem(request, traceId, 502, 'BAD_GATEWAY',
      'Bad gateway', 'The API service returned an invalid response.');
  }

  if (upstream.status >= 400) {
    if (!PROBLEM_CONTENT_TYPE.test(contentType)
        || !isValidProblem(responseValue, upstream.status, requestPath(request))) {
      return problem(request, traceId, 502, 'BAD_GATEWAY',
        'Bad gateway', 'The API service returned an invalid error response.');
    }
    headers.set('x-trace-id', responseValue.traceId);
    return new Response(responseBody, { status: upstream.status, headers });
  }

  if (PROBLEM_CONTENT_TYPE.test(contentType) || isErrorPayload(responseValue)) {
    return problem(request, traceId, 502, 'BAD_GATEWAY',
      'Bad gateway', 'The API service returned an invalid successful response.');
  }

  headers.set('x-trace-id', validTraceId(upstream.headers.get('x-trace-id'), traceId));
  return new Response(responseBody, { status: upstream.status, headers });
}

export function createOnRequest(fetchImpl = (...args) => globalThis.fetch(...args)) {
  return async function onRequest(context) {
    const request = context?.request;
    const traceId = request ? traceIdFor(request) : crypto.randomUUID();
    try {
      return await handleRequest(context, traceId, fetchImpl);
    } catch {
      return problem(request, traceId, 502, 'BAD_GATEWAY',
        'Bad gateway', 'The API service could not process this request.');
    }
  };
}

