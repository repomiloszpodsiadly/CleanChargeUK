import { spawn } from 'node:child_process';
import { createServer } from 'node:net';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { randomUUID } from 'node:crypto';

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
  if (!regionsResponse.ok || !Array.isArray(regions) || regions.length === 0) throw new Error('API proxy did not return the region catalog');
  const dailyResponse = await fetch(`${frontendUrl}/api/v1/energy/daily`);
  const daily = await dailyResponse.json();
  if (!dailyResponse.ok || !Array.isArray(daily.days) || daily.days.length === 0) throw new Error('API proxy did not return deterministic upstream data');
  const invalid = await fetch(`${frontendUrl}/api/v1/planner/optimal-window?hours=0`);
  const problem = await invalid.json();
  if (invalid.status !== 400 || problem.status !== 400) throw new Error('API proxy did not preserve the API error response');
  console.log('Compose smoke passed: frontend root/deep link/health, Pages routes/headers, API catalog/data proxy, and Problem Details error.');
} catch (error) {
  await run([...compose, 'logs', '--no-color', '--tail', '120', 'backend', 'postgres', 'carbon-stub'], env).catch(() => {});
  throw error;
} finally {
  if (attemptedStart) await run([...compose, 'down', '--volumes', '--remove-orphans'], env);
}
