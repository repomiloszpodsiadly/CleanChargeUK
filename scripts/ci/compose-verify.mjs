import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:net';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import { createOnRequest } from '../../cleancharge-frontend/src/proxy/pages-api-proxy.js';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const project = `ccuk-ci-${randomUUID().replaceAll('-', '').slice(0, 12)}`;

async function freePort() {
  const server = createServer();
  await new Promise((resolveListen, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolveListen);
  });
  const { port } = server.address();
  await new Promise((resolveClose, reject) => server.close(error => error ? reject(error) : resolveClose()));
  return String(port);
}

function run(args, env) {
  return new Promise((resolveRun, rejectRun) => {
    const child = spawn('docker', args, { cwd: root, env, stdio: 'inherit' });
    child.once('error', rejectRun);
    child.once('exit', code => code === 0 ? resolveRun() : rejectRun(new Error(`docker ${args.join(' ')} exited ${code}`)));
  });
}

async function waitFor(url, validate, deadline) {
  let lastError;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(url, { signal: AbortSignal.timeout(3000) });
      if (await validate(response)) return response;
      lastError = new Error(`${url} returned ${response.status}`);
    } catch (error) {
      lastError = error;
    }
    await new Promise(resolveWait => setTimeout(resolveWait, 2000));
  }
  throw lastError ?? new Error(`Timed out waiting for ${url}`);
}

function assertStaticSecurityHeaders(response, description) {
  assert.equal(response.headers.get('x-content-type-options'), 'nosniff',
    `${description} must prevent MIME sniffing`);
  assert.equal(response.headers.get('x-frame-options'), 'DENY',
    `${description} must reject framing`);
  assert.equal(response.headers.get('referrer-policy'), 'strict-origin-when-cross-origin',
    `${description} must use the agreed referrer policy`);
  assert.match(response.headers.get('content-security-policy') ?? '', /default-src 'self'/,
    `${description} must carry the application CSP`);
}

const EXPECTED_FUELS = ['biomass', 'coal', 'imports', 'gas', 'nuclear', 'other', 'hydro', 'solar', 'wind'];
const EXPECTED_SHARES = { biomass: 0, coal: 0, imports: 0, gas: 45, nuclear: 0, other: 0, hydro: 0, solar: 0, wind: 55 };
const LONDON_DATE_FORMAT = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Europe/London', year: 'numeric', month: '2-digit', day: '2-digit',
});
const LONDON_MIDNIGHT_FORMAT = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Europe/London', year: 'numeric', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
});

function londonDateKey(instant) {
  const parts = Object.fromEntries(LONDON_DATE_FORMAT.formatToParts(instant).map(part => [part.type, part.value]));
  return `${parts.year}-${parts.month}-${parts.day}`;
}

function shiftDate(dateKey, days) {
  const [year, month, day] = dateKey.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10);
}

function londonMidnightEpoch(dateKey) {
  const [year, month, day] = dateKey.split('-').map(Number);
  const targetUtc = Date.UTC(year, month - 1, day);
  let guess = targetUtc;
  for (let attempt = 0; attempt < 4; attempt += 1) {
    const parts = Object.fromEntries(LONDON_MIDNIGHT_FORMAT.formatToParts(new Date(guess))
      .map(part => [part.type, part.value]));
    const representedUtc = Date.UTC(Number(parts.year), Number(parts.month) - 1, Number(parts.day),
      Number(parts.hour), Number(parts.minute), Number(parts.second));
    const adjustment = targetUtc - representedUtc;
    guess += adjustment;
    if (adjustment === 0) return guess;
  }
  throw new Error(`Could not resolve Europe/London midnight for ${dateKey}`);
}

function expectedLondonSlots(dateKey) {
  const slots = (londonMidnightEpoch(shiftDate(dateKey, 1)) - londonMidnightEpoch(dateKey)) / 1_800_000;
  assert.ok([46, 48, 50].includes(slots), `${dateKey} has an unexpected London slot count: ${slots}`);
  return slots;
}

function assertMix(mix, description) {
  assert.ok(Array.isArray(mix), `${description} is not an array`);
  assert.equal(mix.length, EXPECTED_FUELS.length, `${description} must include all nine fuel categories`);
  const shares = Object.fromEntries(mix.map(item => [item.fuel, item.percentage]));
  assert.deepEqual(Object.keys(shares).sort(), [...EXPECTED_FUELS].sort(), `${description} fuel categories differ`);
  for (const [fuel, expected] of Object.entries(EXPECTED_SHARES)) {
    assert.ok(Number.isFinite(shares[fuel]) && shares[fuel] >= 0 && shares[fuel] <= 100,
      `${description} has an invalid ${fuel} share`);
    assert.ok(Math.abs(shares[fuel] - expected) < 1e-8,
      `${description} expected ${fuel}=${expected}, received ${shares[fuel]}`);
  }
  assert.ok(Math.abs(Object.values(shares).reduce((sum, share) => sum + share, 0) - 100) < 1e-8,
    `${description} shares do not total 100`);
}

function assertDaily(snapshot, expectedRegionId, description) {
  assert.equal(snapshot.source, 'carbon-intensity-api', `${description} source differs`);
  assert.equal(snapshot.regionId, expectedRegionId, `${description} region differs`);
  assert.equal(snapshot.currentStatus, 'COMPLETE', `${description} current slot is not complete`);
  assert.equal(snapshot.currentCleanEnergyPercentage, 55, `${description} current clean share differs`);
  assertMix(snapshot.currentMix, `${description} current mix`);
  const asOf = new Date(snapshot.asOf);
  assert.ok(Number.isFinite(asOf.getTime()), `${description} has an invalid asOf timestamp`);
  assert.ok(Array.isArray(snapshot.days) && snapshot.days.length === 3,
    `${description} must contain the three requested London days`);
  assert.equal(snapshot.days[0].date, londonDateKey(asOf), `${description} first day is not the London asOf date`);
  for (const day of snapshot.days) {
    const expectedSlots = expectedLondonSlots(day.date);
    assert.equal(day.expectedSlots, expectedSlots, `${description} ${day.date} expected slot count differs`);
    assert.equal(day.validSlots, expectedSlots, `${description} ${day.date} valid slot count differs`);
    assert.equal(day.coveragePercentage, 100, `${description} ${day.date} coverage is not complete`);
    assert.equal(day.status, 'COMPLETE', `${description} ${day.date} status is not COMPLETE`);
    assert.equal(day.cleanEnergyPercentage, 55, `${description} ${day.date} clean share differs`);
    assertMix(day.mix, `${description} ${day.date} mix`);
  }
}

function assertForecast(forecast, expectedRegionId, description) {
  assert.equal(forecast.source, 'carbon-intensity-api', `${description} source differs`);
  assert.equal(forecast.regionId, expectedRegionId, `${description} region differs`);
  assert.equal(forecast.intervalMinutes, 30, `${description} must use half-hour slots`);
  const asOf = Date.parse(forecast.asOf);
  const from = Date.parse(forecast.from);
  const to = Date.parse(forecast.to);
  assert.ok(Number.isFinite(asOf) && Number.isFinite(from) && Number.isFinite(to),
    `${description} timestamps must be valid`);
  assert.ok(from >= asOf && to <= asOf + 48 * 60 * 60 * 1000,
    `${description} must stay inside the rolling 48-hour horizon`);
  const expectedSlots = from === asOf && to - from === 96 * 30 * 60 * 1000 ? 96 : 95;
  assert.equal(forecast.slots.length, expectedSlots, `${description} slot count differs`);
  assert.equal(forecast.generation.expectedSlots, expectedSlots, `${description} generation denominator differs`);
  assert.equal(forecast.generation.validSlots, expectedSlots, `${description} generation coverage differs`);
  assert.equal(forecast.intensity.expectedSlots, expectedSlots, `${description} intensity denominator differs`);
  assert.equal(forecast.intensity.validSlots, expectedSlots, `${description} intensity coverage differs`);
  for (const [index, slot] of forecast.slots.entries()) {
    assert.equal(Date.parse(slot.from), from + index * 30 * 60 * 1000,
      `${description} UTC axis is not contiguous at ${index}`);
    assert.equal(Date.parse(slot.to) - Date.parse(slot.from), 30 * 60 * 1000,
      `${description} slot duration differs at ${index}`);
  }
  const intensityValue = forecast.slots.find(slot => slot.carbonIntensity?.actual !== null)?.carbonIntensity;
  assert.ok(intensityValue, `${description} has no actual intensity value`);
  assert.equal(intensityValue.unit, 'gCO2/kWh', `${description} intensity unit differs`);
  assert.notEqual(intensityValue.actual, intensityValue.forecast,
    `${description} actual and forecast values were conflated`);
}

function assertRegionalBatch(batch, description) {
  assert.equal(batch.source, 'carbon-intensity-api', `${description} source differs`);
  assert.equal(batch.intervalMinutes, 30, `${description} must use half-hour slots`);
  assert.ok([95, 96].includes(batch.timeline.length), `${description} timeline length differs`);
  assert.equal(batch.regions.length, 14, `${description} must include all DNO regions`);
  assert.deepEqual(batch.regions.map(region => region.regionId), Array.from({ length: 14 }, (_, i) => i + 1),
    `${description} region IDs differ`);
  for (const region of batch.regions.slice(0, 13)) {
    assert.equal(region.slots.length, batch.timeline.length, `${description} region ${region.regionId} is misaligned`);
    assert.equal(region.generation.validSlots, batch.timeline.length,
      `${description} region ${region.regionId} generation is incomplete`);
    assert.equal(region.intensity.validSlots, batch.timeline.length,
      `${description} region ${region.regionId} intensity is incomplete`);
  }
  const partial = batch.regions[13];
  assert.equal(partial.generation.status, 'PARTIAL', `${description} partial generation status differs`);
  assert.equal(partial.intensity.status, 'PARTIAL', `${description} partial intensity status differs`);
  assert.equal(partial.generation.validSlots, batch.timeline.length - 1,
    `${description} partial generation count differs`);
  assert.equal(partial.intensity.validSlots, batch.timeline.length - 1,
    `${description} partial intensity count differs`);
  assert.ok(partial.slots.some(slot => slot.cleanEnergyPercentage === null && slot.carbonIntensity === null),
    `${description} must retain explicit gaps rather than inventing zeros`);
  const intensityValue = batch.regions[0].slots.find(slot => slot.carbonIntensity?.actual !== null)?.carbonIntensity;
  assert.ok(intensityValue && intensityValue.actual !== intensityValue.forecast,
    `${description} actual and forecast intensity must remain distinct`);
}

const ports = new Set();
while (ports.size < 3) ports.add(await freePort());
const [postgresPort, backendPort, frontendPort] = [...ports];
const env = {
  ...process.env,
  POSTGRES_HOST_PORT: postgresPort,
  BACKEND_HOST_PORT: backendPort,
  FRONTEND_HOST_PORT: frontendPort,
  POSTGRES_ENV_FILE: '.env.postgres.ci.example',
  BACKEND_ENV_FILE: '.env.backend.ci.example',
  APP_ALLOWED_WRITE_ORIGINS: `http://127.0.0.1:${frontendPort},https://pages.compose-verify.test`,
};
const compose = ['compose', '--env-file', '.env.ci.example', '-f', 'docker-compose.yml', '-f', 'docker-compose.ci.yml', '-p', project];
const frontendUrl = `http://127.0.0.1:${env.FRONTEND_HOST_PORT}`;
const backendUrl = `http://127.0.0.1:${env.BACKEND_HOST_PORT}`;
const nginxOrigin = frontendUrl;
const pagesOrigin = 'https://pages.compose-verify.test';
let attemptedStart = false;

try {
  attemptedStart = true;
  await run([...compose, 'up', '--build', '-d'], env);
  const deadline = Date.now() + 180_000;
  await waitFor(`${frontendUrl}/healthz`, async response => response.ok && (await response.text()).trim() === 'ok', deadline);
  const home = await waitFor(frontendUrl, async response => response.ok && (await response.text()).includes('<app-root'), deadline);
  if (!home.ok) throw new Error('Frontend root did not return the SPA shell');
  assertStaticSecurityHeaders(home, 'Nginx home page');
  const csp = home.headers.get('content-security-policy') ?? '';
  for (const requiredDirective of ["worker-src 'self'", 'connect-src', 'https://tiles.openfreemap.org', 'img-src']) {
    if (!csp.includes(requiredDirective)) throw new Error(`Production CSP is missing ${requiredDirective}`);
  }
  if (/(?:^|[\s;])https:(?:[\s;]|$)/.test(csp) || csp.includes('blob:') || csp.includes('unsafe-eval')) {
    throw new Error('Production CSP contains an unnecessarily broad map or script source');
  }
  const routeConfigResponse = await fetch(`${frontendUrl}/_routes.json`);
  const routeConfig = await routeConfigResponse.json();
  if (!routeConfigResponse.ok || JSON.stringify(routeConfig.include) !== JSON.stringify(['/api/*'])) {
    throw new Error('Cloudflare Pages Functions are not restricted to the API prefix');
  }
  const headersConfigResponse = await fetch(`${frontendUrl}/_headers`);
  const headersConfig = await headersConfigResponse.text();
  if (!headersConfigResponse.ok || !headersConfig.includes('Content-Security-Policy:') || !headersConfig.includes('Cache-Control: no-store')) {
    throw new Error('Cloudflare Pages static headers were not included in the production build');
  }
  if (!headersConfig.includes("worker-src 'self'") || !headersConfig.includes('https://tiles.openfreemap.org')
      || headersConfig.includes('unsafe-eval') || headersConfig.includes('blob:')) {
    throw new Error('Cloudflare Pages CSP does not match the map’s same-origin worker and exact tile host');
  }
  const deepLink = await fetch(`${frontendUrl}/a/deep/link`);
  if (!deepLink.ok || !(await deepLink.text()).includes('<app-root')) throw new Error('SPA deep link did not return index.html');
  assertStaticSecurityHeaders(deepLink, 'Nginx SPA deep link');
  const explore = await fetch(`${frontendUrl}/explore`);
  if (!explore.ok || !(await explore.text()).includes('<app-root')) throw new Error('Explore deep link did not return index.html');
  const reservationsRoute = await fetch(`${frontendUrl}/reservations`);
  if (!reservationsRoute.ok || !(await reservationsRoute.text()).includes('<app-root')) {
    throw new Error('Reservations deep link did not return index.html');
  }
  assertStaticSecurityHeaders(reservationsRoute, 'Nginx reservations deep link');
  const indexResponse = await fetch(`${frontendUrl}/index.html`);
  assertStaticSecurityHeaders(indexResponse, 'Nginx index.html');
  const indexMarkup = await indexResponse.text();
  const staticAssets = [...indexMarkup.matchAll(/(?:src|href)="([^"]+\.(?:js|css))"/g)].map(match => match[1]);
  assert.ok(staticAssets.some(asset => asset.endsWith('.js')), 'index.html must reference a JavaScript asset');
  assert.ok(staticAssets.some(asset => asset.endsWith('.css')), 'index.html must reference a CSS asset');
  for (const asset of staticAssets) {
    const response = await fetch(new URL(asset, frontendUrl));
    assert.equal(response.status, 200, `Nginx asset ${asset} must be served`);
    assertStaticSecurityHeaders(response, `Nginx asset ${asset}`);
  }
  const geometryResponse = await fetch(`${frontendUrl}/maps/dno-regions.geojson`);
  assertStaticSecurityHeaders(geometryResponse, 'Nginx DNO geometry');
  const geometryType = geometryResponse.headers.get('content-type') ?? '';
  const geometry = await geometryResponse.json();
  assert.equal(geometryResponse.status, 200, 'DNO geometry asset must be served as a static file');
  assert.match(geometryType, /application\/(?:geo\+json|json)/i, 'DNO geometry must use a JSON MIME type');
  assert.equal(geometry.type, 'FeatureCollection', 'DNO geometry must not be replaced by the SPA shell');
  assert.deepEqual(geometry.features.map(feature => feature.properties.regionId).sort((a, b) => a - b),
    Array.from({ length: 14 }, (_, index) => index + 1), 'geometry asset must contain the 14 stable DNO region IDs');
  assert.ok(Buffer.byteLength(JSON.stringify(geometry)) < 2 * 1024 * 1024, 'DNO geometry asset must remain under 2 MiB');
  const workerResponse = await fetch(`${frontendUrl}/assets/maplibre-gl-worker.mjs`);
  assertStaticSecurityHeaders(workerResponse, 'Nginx MapLibre worker');
  assert.equal(workerResponse.status, 200, 'same-origin MapLibre worker asset must be served');
  assert.match(workerResponse.headers.get('content-type') ?? '', /javascript/i, 'MapLibre worker must be served with a JavaScript MIME type');
  const regionsResponse = await fetch(`${frontendUrl}/api/v1/energy/regions`);
  const regions = await regionsResponse.json();
  assert.equal(regionsResponse.status, 200, 'Nginx API proxy did not return the region catalog');
  assert.deepEqual(regions.map(region => region.id), Array.from({ length: 14 }, (_, index) => index + 1),
    'region catalog must contain exactly DNO IDs 1 through 14');
  assert.equal(regions.find(region => region.id === 6)?.name, 'North Wales',
    'the region catalog must retain the application label for region 6');
  const dailyResponse = await fetch(`${frontendUrl}/api/v1/energy/daily`);
  const daily = await dailyResponse.json();
  assert.equal(dailyResponse.status, 200, 'Nginx API proxy did not return daily data');
  assertDaily(daily, null, 'Nginx national daily');
  const forecastResponse = await fetch(`${frontendUrl}/api/v1/energy/forecast`);
  const forecast = await forecastResponse.json();
  assert.equal(forecastResponse.status, 200, 'Nginx API proxy did not return the forecast timeline');
  assertForecast(forecast, null, 'Nginx national forecast');
  const batchResponse = await fetch(`${frontendUrl}/api/v1/energy/regions/forecast`);
  const batchBytes = Buffer.from(await batchResponse.arrayBuffer());
  const regionalBatch = JSON.parse(batchBytes.toString('utf8'));
  assert.equal(batchResponse.status, 200, 'Nginx API proxy did not return the regional forecast batch');
  assert.ok(batchBytes.byteLength < 512 * 1024, 'Nginx regional batch exceeded the proxy response limit');
  assertRegionalBatch(regionalBatch, 'Nginx regional forecast batch');
  const invalid = await fetch(`${frontendUrl}/api/v1/planner/optimal-window?hours=0`, {
    headers: { 'x-trace-id': 'compose-verify-nginx-0001' },
  });
  const problem = await invalid.json();
  assert.equal(invalid.status, 400, 'Nginx API proxy did not preserve the validation status');
  assert.equal(problem.status, 400, 'Nginx API proxy returned a mismatched Problem Details status');
  assert.equal(problem.instance, '/api/v1/planner/optimal-window', 'Problem Details instance must contain the API path only');
  assert.equal(problem.traceId, 'compose-verify-nginx-0001', 'Problem Details body lost the request trace ID');
  assert.equal(invalid.headers.get('x-trace-id'), problem.traceId, 'Problem Details trace header and body differ');
  assert.ok(typeof problem.code === 'string' && !Object.hasOwn(problem, 'errorCode'),
    'API error must use the canonical code field');

  const testBackendOrigin = 'https://cleancharge-backend.compose-verify.test';
  const forwardedPaths = [];
  const pagesHandler = createOnRequest(async (target, init) => {
    const upstream = new URL(target);
    assert.equal(upstream.origin, testBackendOrigin, 'Pages handler changed the configured backend origin');
    forwardedPaths.push(upstream.pathname + upstream.search);
    upstream.protocol = 'http:';
    upstream.hostname = '127.0.0.1';
    upstream.port = env.BACKEND_HOST_PORT;
    return fetch(upstream, init);
  });
  async function callPagesHandler(path, traceId, init = {}) {
    return pagesHandler({
      request: new Request(`https://pages.compose-verify.test${path}`, {
        ...init,
        headers: new Headers({ ...Object.fromEntries(new Headers(init.headers)), 'x-trace-id': traceId }),
      }),
      env: { BACKEND_ORIGIN: testBackendOrigin },
    });
  }

  const pagesRegionsResponse = await callPagesHandler('/api/v1/energy/regions', 'compose-pages-regions-001');
  const pagesRegions = await pagesRegionsResponse.json();
  assert.equal(pagesRegionsResponse.status, 200, 'Pages handler could not reach the running backend catalog');
  assert.deepEqual(pagesRegions.map(region => region.id), Array.from({ length: 14 }, (_, index) => index + 1),
    'Pages handler catalog response must contain exactly DNO IDs 1 through 14');
  assert.equal(forwardedPaths.at(-1), '/api/v1/energy/regions', 'Pages handler did not preserve the catalog path');

  const nationalPath = '/api/v1/energy/daily';
  const pagesNationalResponse = await callPagesHandler(nationalPath, 'compose-pages-national-001');
  assert.equal(pagesNationalResponse.status, 200, 'Pages handler could not reach national daily data');
  assertDaily(await pagesNationalResponse.json(), null, 'Pages national daily');
  assert.equal(forwardedPaths.at(-1), nationalPath, 'Pages handler did not preserve the national API path');

  const regionPath = '/api/v1/energy/daily?regionId=6';
  const pagesRegionResponse = await callPagesHandler(regionPath, 'compose-pages-region-0001');
  assert.equal(pagesRegionResponse.status, 200, 'Pages handler could not deserialize region 6 data from the running backend');
  assertDaily(await pagesRegionResponse.json(), 6, 'Pages region 6 daily');
  assert.equal(forwardedPaths.at(-1), regionPath, 'Pages handler did not preserve the region query');

  const pagesForecastPath = '/api/v1/energy/forecast?regionId=6';
  const pagesForecastResponse = await callPagesHandler(pagesForecastPath, 'compose-pages-forecast-001');
  assert.equal(pagesForecastResponse.status, 200, 'Pages handler could not reach a regional forecast');
  assertForecast(await pagesForecastResponse.json(), 6, 'Pages regional forecast');
  assert.equal(forwardedPaths.at(-1), pagesForecastPath, 'Pages handler did not preserve the forecast query');

  const pagesBatchPath = '/api/v1/energy/regions/forecast';
  const pagesBatchResponse = await callPagesHandler(pagesBatchPath, 'compose-pages-batch-0001');
  const pagesBatchBytes = Buffer.from(await pagesBatchResponse.arrayBuffer());
  assert.equal(pagesBatchResponse.status, 200, 'Pages handler could not reach the regional forecast batch');
  assert.ok(pagesBatchBytes.byteLength < 512 * 1024, 'Pages regional batch exceeded the proxy response limit');
  assertRegionalBatch(JSON.parse(pagesBatchBytes.toString('utf8')), 'Pages regional forecast batch');
  assert.equal(forwardedPaths.at(-1), pagesBatchPath, 'Pages handler did not preserve the regional batch path');

  const plannerPath = '/api/v1/planner/optimal-window?hours=2&regionId=6';
  const plannerResponse = await callPagesHandler(plannerPath, 'compose-pages-planner-0001');
  const planner = await plannerResponse.json();
  assert.equal(plannerResponse.status, 200, 'Pages handler could not reach the planner');
  assert.equal(forwardedPaths.at(-1), plannerPath, 'Pages handler did not preserve the planner path and query');
  assert.equal(planner.status, 'AVAILABLE', 'planner did not find a deterministic clean window');
  assert.equal(planner.hours, 2, 'planner did not preserve the requested duration');
  assert.equal(planner.regionId, 6, 'planner did not preserve region 6');
  assert.equal(planner.averageCleanEnergyPercentage, 55, 'planner clean score differs from the test dataset');
  const plannerAsOf = Date.parse(planner.asOf);
  const plannerStart = Date.parse(planner.start);
  const plannerEnd = Date.parse(planner.end);
  assert.ok(Number.isFinite(plannerAsOf) && Number.isFinite(plannerStart) && Number.isFinite(plannerEnd),
    'planner timestamps must be valid');
  assert.ok(plannerStart >= plannerAsOf && plannerEnd <= plannerAsOf + 48 * 60 * 60 * 1000,
    'planner window must be current and stay within the 48-hour horizon');
  assert.equal(plannerEnd - plannerStart, planner.hours * 60 * 60 * 1000,
    'planner window must match the requested contiguous duration');
  const fractionalDigits = planner.asOf.match(/\.(\d+)Z$/)?.[1] ?? '';
  const hasSubMillisecondNanos = /[1-9]/.test(fractionalDigits.slice(3));
  const alignedAsOf = plannerAsOf % (30 * 60 * 1000) === 0 && !hasSubMillisecondNanos;
  const expectedPlannerSlots = alignedAsOf ? 96 : 95;
  assert.equal(planner.expectedSlots, expectedPlannerSlots,
    'planner denominator must contain only full half-hour slots in its rolling horizon');
  assert.ok(Number.isInteger(planner.validSlots) && planner.validSlots >= 0
    && planner.validSlots <= planner.expectedSlots, 'planner valid slot count must fit its horizon');
  assert.ok(Number.isFinite(planner.coveragePercentage)
    && planner.coveragePercentage >= 0 && planner.coveragePercentage <= 100,
  'planner coverage percentage must be bounded');
  const expectedCoverageStatus = planner.validSlots === 0 ? 'UNAVAILABLE'
    : planner.validSlots === planner.expectedSlots ? 'COMPLETE' : 'PARTIAL';
  assert.equal(planner.coverageStatus, expectedCoverageStatus, 'planner coverage status must match valid slots');
  assert.ok(Math.abs(planner.coveragePercentage - planner.validSlots * 100 / planner.expectedSlots) < 0.0001,
    'planner coverage percentage must use the reported slot denominator');

  const invalidPath = '/api/v1/planner/optimal-window?hours=0&regionId=6';
  const pagesInvalidResponse = await callPagesHandler(invalidPath, 'compose-pages-invalid-0001');
  const pagesProblem = await pagesInvalidResponse.json();
  assert.equal(pagesInvalidResponse.status, 400, 'Pages handler did not preserve invalid planner status');
  assert.equal(forwardedPaths.at(-1), invalidPath, 'Pages handler did not preserve the invalid request path');
  assert.equal(pagesProblem.status, 400, 'Pages handler Problem Details status differs');
  assert.equal(pagesProblem.instance, '/api/v1/planner/optimal-window', 'Pages Problem Details instance must be path-only');
  assert.equal(pagesProblem.traceId, 'compose-pages-invalid-0001', 'Pages Problem Details body lost the request trace ID');
  assert.equal(pagesInvalidResponse.headers.get('x-trace-id'), pagesProblem.traceId,
    'Pages Problem Details trace header and body differ');
  assert.ok(typeof pagesProblem.code === 'string' && !Object.hasOwn(pagesProblem, 'errorCode'),
    'Pages handler must preserve the canonical Problem Details code field');

  function responseCookies(response) {
    if (typeof response.headers.getSetCookie === 'function') return response.headers.getSetCookie();
    const combined = response.headers.get('set-cookie');
    return combined === null ? [] : [combined];
  }

  function saveCookies(jar, response) {
    for (const cookie of responseCookies(response)) {
      const pair = cookie.split(';', 1)[0];
      const separator = pair.indexOf('=');
      if (separator < 1) continue;
      const name = pair.slice(0, separator);
      const value = pair.slice(separator + 1);
      if (/;\s*max-age=0(?:;|$)/i.test(cookie)) jar.delete(name);
      else jar.set(name, value);
    }
  }

  async function bookingRequest(proxy, path, { jar, origin, method = 'GET', body } = {}) {
    const headers = new Headers({ 'x-trace-id': randomUUID() });
    if (origin) headers.set('origin', origin);
    if (jar?.size) headers.set('cookie', [...jar].map(([name, value]) => `${name}=${value}`).join('; '));
    if (method !== 'GET' && method !== 'HEAD' && jar?.has('XSRF-TOKEN')) {
      headers.set('x-xsrf-token', jar.get('XSRF-TOKEN'));
    }
    let requestBody;
    if (body !== undefined) {
      headers.set('content-type', 'application/json');
      requestBody = JSON.stringify(body);
    }
    const response = await proxy(path, { method, headers, body: requestBody, redirect: 'manual' });
    bookingRequestMetadata.set(response, {
      requiredCookieNamesPresent: {
        CCUK_SESSION: jar?.has('CCUK_SESSION') ?? false,
        'XSRF-TOKEN': jar?.has('XSRF-TOKEN') ?? false,
      },
      requiredHeaderNamesPresent: {
        Origin: headers.has('origin'),
        'X-XSRF-TOKEN': headers.has('x-xsrf-token'),
      },
      csrfHeaderMatchesCookie: headers.has('x-xsrf-token')
        && headers.get('x-xsrf-token') === jar?.get('XSRF-TOKEN'),
    });
    if (jar) saveCookies(jar, response);
    return response;
  }

  const bookingRequestMetadata = new WeakMap();

  async function bookingFailureDiagnostics(response, { method, path, origin }) {
    let problem = null;
    try {
      const body = await response.clone().json();
      if (body && typeof body === 'object' && !Array.isArray(body)) problem = body;
    } catch {
      // The status and request metadata below remain useful for a non-JSON response.
    }
    const configuredOrigins = env.APP_ALLOWED_WRITE_ORIGINS
      ?? 'http://localhost:3000,http://127.0.0.1:3000,http://localhost:4200,http://127.0.0.1:4200';
    const allowedOrigins = configuredOrigins.split(',').map(value => value.trim());
    const requestMetadata = bookingRequestMetadata.get(response);
    const boundedString = (value, maxLength) => typeof value === 'string' ? value.slice(0, maxLength) : null;
    return JSON.stringify({
      status: response.status,
      problemCode: boundedString(problem?.code, 64),
      problemTitle: boundedString(problem?.title, 100),
      traceId: boundedString(problem?.traceId ?? response.headers.get('x-trace-id'), 64),
      method,
      path,
      requiredCookieNamesPresent: requestMetadata?.requiredCookieNamesPresent ?? {},
      requiredHeaderNamesPresent: requestMetadata?.requiredHeaderNamesPresent ?? {},
      csrfHeaderMatchesCookie: requestMetadata?.csrfHeaderMatchesCookie ?? false,
      originMatchesConfiguredAllowlist: Boolean(origin) && allowedOrigins.includes(origin),
    });
  }

  async function bootstrapIdentity(proxy, origin, description) {
    const jar = new Map();
    const csrf = await bookingRequest(proxy, '/api/v1/session/csrf', { jar });
    assert.equal(csrf.status, 204, `${description} CSRF bootstrap failed`);
    assert.equal(csrf.headers.get('cache-control'), 'no-store', `${description} CSRF response must not be cached`);
    const csrfCookies = responseCookies(csrf);
    assert.equal(csrfCookies.filter(cookie => cookie.startsWith('XSRF-TOKEN=')).length, 1,
      `${description} must receive one readable XSRF cookie`);
    assert.doesNotMatch(csrfCookies.find(cookie => cookie.startsWith('XSRF-TOKEN=')) ?? '', /;\s*HttpOnly/i,
      `${description} XSRF cookie must be readable by Angular`);

    const session = await bookingRequest(proxy, '/api/v1/session', { jar, origin, method: 'POST' });
    assert.equal(session.status, 200, `${description} session bootstrap failed`);
    assert.equal(session.headers.get('cache-control'), 'no-store', `${description} session response must not be cached`);
    const sessionBody = await session.json();
    assert.deepEqual(Object.keys(sessionBody), ['expiresAt'], `${description} session body must not expose an owner or token`);
    const sessionCookies = responseCookies(session);
    const sessionCookie = sessionCookies.find(cookie => cookie.startsWith('CCUK_SESSION='));
    assert.ok(sessionCookie, `${description} session cookie was not returned separately`);
    assert.match(sessionCookie, /;\s*HttpOnly/i, `${description} session cookie must be HttpOnly`);
    assert.match(sessionCookie, /;\s*SameSite=Lax/i, `${description} session cookie must use SameSite=Lax`);
    assert.match(sessionCookie, /;\s*Path=\//i, `${description} session cookie must use the root path`);
    assert.match(sessionCookie, /;\s*Max-Age=2592000/i, `${description} session cookie must last 30 days`);
    assert.doesNotMatch(sessionCookie, /;\s*Secure/i, `${description} local HTTP session cookie must not claim Secure`);
    assert.doesNotMatch(JSON.stringify(sessionBody), /CCUK_SESSION|token|owner/i,
      `${description} response must not expose cookie contents or identity fields`);
    assert.ok(jar.has('CCUK_SESSION') && jar.has('XSRF-TOKEN'), `${description} cookie jar is incomplete`);
    return { jar, origin };
  }

  function privateResponse(response, description) {
    assert.match(response.headers.get('cache-control') ?? '', /no-store/i,
      `${description} private response must be no-store`);
  }

  const nginxBookingProxy = (path, init) => fetch(`${frontendUrl}${path}`, init);
  const pagesBookingProxy = (path, init) => callPagesHandler(path, init.headers.get('x-trace-id'), init);
  const directBackendRequest = (path, init) => fetch(`${backendUrl}${path}`, init);
  const chargersResponse = await bookingRequest(nginxBookingProxy, '/api/v1/chargers');
  const chargerCatalog = await chargersResponse.json();
  const chargers = chargerCatalog.chargers;
  assert.equal(chargersResponse.status, 200, 'Nginx did not expose the seeded charger catalogue');
  assert.ok(Array.isArray(chargers), 'charger API response must expose a chargers array');
  assert.equal(chargers.length, 14, 'charger catalogue must contain exactly 14 demo rows');
  assert.ok(chargers.every(charger => charger.active && charger.source === 'DEMO'),
    'catalogue entries must be active synthetic demo chargers');
  assert.deepEqual(chargers.map(charger => charger.id), [...chargers.map(charger => charger.id)].sort(),
    'charger catalog must use stable ascending ID order');
  assert.ok(chargers.some(charger => charger.id === 'demo-london-01')
    && chargers.some(charger => charger.id === 'demo-manchester-01'), 'demo chargers are missing');

  const ownerA = await bootstrapIdentity(nginxBookingProxy, nginxOrigin, 'Nginx owner A');
  const ownerB = await bootstrapIdentity(pagesBookingProxy, pagesOrigin, 'Pages owner B');
  assert.notEqual(ownerA.jar.get('CCUK_SESSION'), ownerB.jar.get('CCUK_SESSION'),
    'independent browser contexts must receive independent anonymous sessions');
  const noSession = await directBackendRequest('/api/v1/reservations', { headers: { origin: nginxOrigin } });
  assert.equal(noSession.status, 401, 'direct backend private route must reject a missing session');
  privateResponse(noSession, 'Unauthenticated direct backend response');
  const invalidSession = await directBackendRequest('/api/v1/reservations', {
    headers: { cookie: 'CCUK_SESSION=invalid-token', origin: nginxOrigin },
  });
  assert.equal(invalidSession.status, 401, 'direct backend private route must reject an invalid session');
  privateResponse(invalidSession, 'Invalid-session direct backend response');
  const invalidOrigin = await bookingRequest(directBackendRequest, '/api/v1/session', {
    jar: ownerA.jar, origin: 'https://attacker.example', method: 'POST',
  });
  assert.equal(invalidOrigin.status, 403, 'direct backend must reject an unapproved Origin');
  privateResponse(invalidOrigin, 'Invalid-origin direct backend response');

  const initialA = await bookingRequest(nginxBookingProxy, '/api/v1/reservations', ownerA);
  const initialB = await bookingRequest(pagesBookingProxy, '/api/v1/reservations', ownerB);
  assert.equal(initialA.status, 200, 'Nginx owner cannot list own reservations');
  assert.equal(initialB.status, 200, 'Pages owner cannot list own reservations');
  assert.ok(ownerA.jar.has('XSRF-TOKEN'), 'Nginx private history read must retain the CSRF cookie for a later write');
  assert.ok(ownerB.jar.has('XSRF-TOKEN'), 'Pages private history read must retain the CSRF cookie for a later write');
  privateResponse(initialA, 'Nginx owner list');
  privateResponse(initialB, 'Pages owner list');
  assert.equal((await initialA.json()).totalElements, 0, 'fresh Nginx owner should have empty history');
  assert.equal((await initialB.json()).totalElements, 0, 'fresh Pages owner should have empty history');

  const bookingStart = new Date(Date.now() + 4 * 24 * 60 * 60 * 1000);
  bookingStart.setUTCHours(14, 15, 0, 0);
  const bookingStartAt = bookingStart.toISOString();
  const bookingEndAt = new Date(bookingStart.getTime() + 2 * 60 * 60 * 1000).toISOString();
  const bookingRequestBody = { chargerId: 'demo-london-01', startAt: bookingStartAt, durationHours: 2 };
  const availabilityPath = chargerId => `/api/v1/chargers/${chargerId}/availability?${new URLSearchParams({
    from: bookingStartAt, to: bookingEndAt,
  })}`;

  const freeBefore = await bookingRequest(nginxBookingProxy, availabilityPath('demo-london-01'));
  assert.equal(freeBefore.status, 200, 'public availability read failed through Nginx');
  const freeBody = await freeBefore.json();
  assert.equal(freeBody.busy.length, 0, 'fresh isolated database should have no booking at the chosen time');

  const createdByA = await bookingRequest(nginxBookingProxy, '/api/v1/reservations', {
    ...ownerA, method: 'POST', body: bookingRequestBody,
  });
  const createFailureDetails = createdByA.status === 201 ? '' : `; safe diagnostics=${await bookingFailureDiagnostics(
    createdByA, { method: 'POST', path: '/api/v1/reservations', origin: ownerA.origin },
  )}`;
  assert.equal(createdByA.status, 201, `Nginx booking should commit for owner A${createFailureDetails}`);
  privateResponse(createdByA, 'Nginx create');
  const reservationA = await createdByA.json();
  assert.equal(reservationA.chargerId, bookingRequestBody.chargerId);
  assert.equal(Date.parse(reservationA.startAt), bookingStart.getTime());
  assert.equal(Date.parse(reservationA.endAt), bookingStart.getTime() + 2 * 60 * 60 * 1000);
  assert.equal(reservationA.durationHours, 2);

  const busyForB = await bookingRequest(pagesBookingProxy, availabilityPath('demo-london-01'));
  const busyBody = await busyForB.json();
  assert.equal(busyForB.status, 200, 'Pages availability read failed');
  assert.deepEqual(Object.keys(busyBody.busy[0]).sort(), ['endAt', 'startAt'],
    'public availability must not expose booking IDs or owners');
  assert.equal(Date.parse(busyBody.busy[0].startAt), bookingStart.getTime());

  const conflict = await bookingRequest(pagesBookingProxy, '/api/v1/reservations', {
    ...ownerB, method: 'POST', body: bookingRequestBody,
  });
  assert.equal(conflict.status, 409, 'overlap through Pages must preserve backend conflict status');
  privateResponse(conflict, 'Pages conflict');
  const conflictBody = await conflict.json();
  assert.equal(conflictBody.status, 409);
  assert.equal(conflictBody.instance, '/api/v1/reservations');
  assert.equal(conflictBody.traceId, conflict.headers.get('x-trace-id'));
  assert.ok(!Object.hasOwn(conflictBody, 'errorCode'));

  const bCannotSeeA = await bookingRequest(pagesBookingProxy, '/api/v1/reservations', ownerB);
  const bHistory = await bCannotSeeA.json();
  assert.equal(bHistory.totalElements, 0, 'owner B must not see owner A history');
  const foreignDelete = await bookingRequest(pagesBookingProxy, `/api/v1/reservations/${reservationA.id}`, {
    ...ownerB, method: 'DELETE',
  });
  assert.equal(foreignDelete.status, 204, 'foreign deletion must have the same private response as a missing booking');
  privateResponse(foreignDelete, 'Foreign delete');
  assert.equal(await foreignDelete.text(), '', 'DELETE must return an empty response body');
  const ownerAHistoryAfterForeignDelete = await bookingRequest(nginxBookingProxy, '/api/v1/reservations', ownerA);
  assert.equal((await ownerAHistoryAfterForeignDelete.json()).totalElements, 1,
    'foreign deletion must preserve owner A history');

  const deleteA = await bookingRequest(nginxBookingProxy, `/api/v1/reservations/${reservationA.id}`, {
    ...ownerA, method: 'DELETE',
  });
  assert.equal(deleteA.status, 204, 'Nginx owner A delete failed');
  privateResponse(deleteA, 'Nginx delete');
  assert.equal(await deleteA.text(), '', 'DELETE must return an empty response body');
  const repeatedDelete = await bookingRequest(nginxBookingProxy, `/api/v1/reservations/${reservationA.id}`, {
    ...ownerA, method: 'DELETE',
  });
  assert.equal(repeatedDelete.status, 204, 'repeated deletion must remain idempotent');
  privateResponse(repeatedDelete, 'Repeated Nginx delete');
  assert.equal(await repeatedDelete.text(), '', 'repeated DELETE must return an empty response body');
  const freeAfterDelete = await bookingRequest(pagesBookingProxy, availabilityPath('demo-london-01'));
  assert.equal((await freeAfterDelete.json()).busy.length, 0, 'deletion must release public availability');

  const rebookB = await bookingRequest(pagesBookingProxy, '/api/v1/reservations', {
    ...ownerB, method: 'POST', body: bookingRequestBody,
  });
  assert.equal(rebookB.status, 201, 'owner B should book after owner A deletion');
  privateResponse(rebookB, 'Pages rebook');
  const reservationB = await rebookB.json();
  const sameTimeDifferentCharger = await bookingRequest(nginxBookingProxy, '/api/v1/reservations', {
    ...ownerA, method: 'POST', body: { ...bookingRequestBody, chargerId: 'demo-manchester-01' },
  });
  assert.equal(sameTimeDifferentCharger.status, 201, 'the same interval on another charger should be allowed');
  privateResponse(sameTimeDifferentCharger, 'Different-charger create');
  const reservationOnDifferentCharger = await sameTimeDifferentCharger.json();

  const directMissingCsrf = await directBackendRequest('/api/v1/reservations', {
    method: 'POST',
    headers: { cookie: `CCUK_SESSION=${ownerA.jar.get('CCUK_SESSION')}`, origin: nginxOrigin,
      'content-type': 'application/json' },
    body: JSON.stringify({ ...bookingRequestBody, chargerId: 'demo-cardiff-01' }),
  });
  assert.equal(directMissingCsrf.status, 403, 'direct backend write must require the CSRF header');
  privateResponse(directMissingCsrf, 'Missing-CSRF direct backend response');

  await run([...compose, 'restart', 'backend'], env);
  await waitFor(`${backendUrl}/actuator/health/readiness`, async response => {
    if (!response.ok) return false;
    return (await response.json()).status === 'UP';
  }, Date.now() + 90_000);
  await run([...compose, 'restart', 'postgres'], env);
  await waitFor(`${backendUrl}/actuator/health/readiness`, async response => {
    if (!response.ok) return false;
    return (await response.json()).status === 'UP';
  }, Date.now() + 90_000);
  const persistedA = await bookingRequest(nginxBookingProxy, '/api/v1/reservations', ownerA);
  const persistedAHistory = await persistedA.json();
  assert.equal(persistedA.status, 200, 'owner A session did not persist across backend/database restart');
  privateResponse(persistedA, 'Persisted Nginx history');
  assert.equal(persistedAHistory.totalElements, 1, 'owner A history should contain only its different-charger booking');
  assert.equal(persistedAHistory.items[0].id, reservationOnDifferentCharger.id,
    'deleted owner A booking reappeared or the different-charger booking did not persist');
  const persistedB = await bookingRequest(pagesBookingProxy, '/api/v1/reservations', ownerB);
  const persistedBHistory = await persistedB.json();
  assert.equal(persistedB.status, 200, 'owner B session did not persist through the Pages handler');
  privateResponse(persistedB, 'Persisted Pages history');
  assert.equal(persistedBHistory.totalElements, 1);
  assert.equal(persistedBHistory.items[0].id, reservationB.id, 'owner B reservation did not persist across restart');

  console.log('Compose verification passed: Nginx/Pages booking APIs, separate CSRF/session cookies, origin and ownership checks, 14 demo chargers, conflict/delete/rebook, different-charger concurrency, restart persistence, plus the existing forecast and proxy assertions.');
} catch (error) {
  await run([...compose, 'logs', '--no-color', '--tail', '120', 'backend', 'postgres', 'carbon-stub'], env).catch(() => {});
  throw error;
} finally {
  if (attemptedStart) await run([...compose, 'down', '--volumes', '--remove-orphans'], env);
}
