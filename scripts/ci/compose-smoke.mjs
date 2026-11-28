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
};
const compose = ['compose', '--env-file', '.env.ci.example', '-f', 'docker-compose.yml', '-f', 'docker-compose.ci.yml', '-p', project];
const frontendUrl = `http://127.0.0.1:${env.FRONTEND_HOST_PORT}`;
let attemptedStart = false;

try {
  attemptedStart = true;
  await run([...compose, 'up', '--build', '-d'], env);
  const deadline = Date.now() + 180_000;
  await waitFor(`${frontendUrl}/healthz`, async response => response.ok && (await response.text()).trim() === 'ok', deadline);
  const home = await waitFor(frontendUrl, async response => response.ok && (await response.text()).includes('<app-root'), deadline);
  if (!home.ok) throw new Error('Frontend root did not return the SPA shell');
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
  const explore = await fetch(`${frontendUrl}/explore`);
  if (!explore.ok || !(await explore.text()).includes('<app-root')) throw new Error('Explore deep link did not return index.html');
  const geometryResponse = await fetch(`${frontendUrl}/maps/dno-regions.geojson`);
  const geometryType = geometryResponse.headers.get('content-type') ?? '';
  const geometry = await geometryResponse.json();
  assert.equal(geometryResponse.status, 200, 'DNO geometry asset must be served as a static file');
  assert.match(geometryType, /application\/(?:geo\+json|json)/i, 'DNO geometry must use a JSON MIME type');
  assert.equal(geometry.type, 'FeatureCollection', 'DNO geometry must not be replaced by the SPA shell');
  assert.deepEqual(geometry.features.map(feature => feature.properties.regionId).sort((a, b) => a - b),
    Array.from({ length: 14 }, (_, index) => index + 1), 'geometry asset must contain the 14 stable DNO region IDs');
  assert.ok(Buffer.byteLength(JSON.stringify(geometry)) < 2 * 1024 * 1024, 'DNO geometry asset must remain under 2 MiB');
  const workerResponse = await fetch(`${frontendUrl}/assets/maplibre-gl-worker.mjs`);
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
    headers: { 'x-trace-id': 'compose-smoke-nginx-0001' },
  });
  const problem = await invalid.json();
  assert.equal(invalid.status, 400, 'Nginx API proxy did not preserve the validation status');
  assert.equal(problem.status, 400, 'Nginx API proxy returned a mismatched Problem Details status');
  assert.equal(problem.instance, '/api/v1/planner/optimal-window', 'Problem Details instance must contain the API path only');
  assert.equal(problem.traceId, 'compose-smoke-nginx-0001', 'Problem Details body lost the request trace ID');
  assert.equal(invalid.headers.get('x-trace-id'), problem.traceId, 'Problem Details trace header and body differ');
  assert.ok(typeof problem.code === 'string' && !Object.hasOwn(problem, 'errorCode'),
    'API error must use the canonical code field');

  const testBackendOrigin = 'https://cleancharge-backend.compose-smoke.test';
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
  async function callPagesHandler(path, traceId) {
    return pagesHandler({
      request: new Request(`https://pages.compose-smoke.test${path}`, {
        headers: { 'x-trace-id': traceId },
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

  console.log('Compose smoke passed: Nginx and Pages forecast paths, regional batch and partial coverage, actual/forecast distinction, London energy assertions, canonical errors, and Spring Boot integration.');
} catch (error) {
  await run([...compose, 'logs', '--no-color', '--tail', '120', 'backend', 'postgres', 'carbon-stub'], env).catch(() => {});
  throw error;
} finally {
  if (attemptedStart) await run([...compose, 'down', '--volumes', '--remove-orphans'], env);
}
