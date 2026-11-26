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
  const deepLink = await fetch(`${frontendUrl}/a/deep/link`);
  if (!deepLink.ok || !(await deepLink.text()).includes('<app-root')) throw new Error('SPA deep link did not return index.html');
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

  console.log('Compose smoke passed: Nginx static/API checks, semantic London energy assertions, canonical errors, and Pages handler integration against Spring Boot.');
} catch (error) {
  await run([...compose, 'logs', '--no-color', '--tail', '120', 'backend', 'postgres', 'carbon-stub'], env).catch(() => {});
  throw error;
} finally {
  if (attemptedStart) await run([...compose, 'down', '--volumes', '--remove-orphans'], env);
}
