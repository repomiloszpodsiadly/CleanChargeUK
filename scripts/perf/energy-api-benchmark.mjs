import { performance } from 'node:perf_hooks';

const mode = process.argv[2] ?? 'warm';
const baseUrl = process.env.CLEANCHARGE_BASE_URL ?? process.argv[3] ?? 'http://127.0.0.1:3000';
const sampleCount = Number(process.env.CLEANCHARGE_BENCHMARK_SAMPLES ?? 100);
const warmupCount = Number(process.env.CLEANCHARGE_BENCHMARK_WARMUP ?? 20);
const concurrency = Number(process.env.CLEANCHARGE_BENCHMARK_CONCURRENCY ?? 25);
const endpoints = [
  { name: 'national-daily', path: '/api/v1/energy/daily' },
  { name: 'national-planner', path: '/api/v1/planner/optimal-window?hours=3' },
  { name: 'regional-batch', path: '/api/v1/energy/regions/forecast' },
];

if (!['warm', 'cold-daily', 'cold-regional-batch', 'concurrent-regional-batch'].includes(mode)) {
  throw new Error(`Unsupported benchmark mode: ${mode}`);
}
if (!Number.isInteger(sampleCount) || sampleCount < 100 || sampleCount > 1000
    || !Number.isInteger(warmupCount) || warmupCount < 1 || warmupCount > 100
    || !Number.isInteger(concurrency) || concurrency < 2 || concurrency > 100) {
  throw new Error('Sample, warmup and concurrency values are outside the supported bounds');
}

async function request(endpoint) {
  const started = performance.now();
  const response = await fetch(new URL(endpoint.path, baseUrl), { headers: { accept: 'application/json' } });
  const body = await response.arrayBuffer();
  return {
    ok: response.status === 200,
    status: response.status,
    elapsedMs: performance.now() - started,
    payloadBytes: body.byteLength,
  };
}

async function measure(endpoint, count, parallel = 1) {
  const results = [];
  for (let offset = 0; offset < count; offset += parallel) {
    const group = Array.from({ length: Math.min(parallel, count - offset) }, () => request(endpoint));
    const settled = await Promise.allSettled(group);
    for (const result of settled) {
      results.push(result.status === 'fulfilled' ? result.value : { ok: false, error: String(result.reason) });
    }
  }
  const successful = results.filter(result => result.ok);
  const sorted = successful.map(result => result.elapsedMs).sort((left, right) => left - right);
  const percentileIndex = sorted.length === 0 ? -1 : Math.ceil(0.95 * sorted.length) - 1;
  return {
    endpoint: endpoint.name,
    requested: results.length,
    successful: successful.length,
    errors: results.length - successful.length,
    concurrency: parallel,
    p95Ms: percentileIndex < 0 ? null : Number(sorted[percentileIndex].toFixed(2)),
    maxPayloadBytes: successful.length === 0 ? null : Math.max(...successful.map(result => result.payloadBytes)),
  };
}

let results;
if (mode === 'warm') {
  for (const endpoint of endpoints) {
    for (let index = 0; index < warmupCount; index += 1) {
      const warmup = await request(endpoint);
      if (!warmup.ok) throw new Error(`${endpoint.name} warmup returned HTTP ${warmup.status}`);
    }
  }
  results = [];
  for (const endpoint of endpoints) results.push(await measure(endpoint, sampleCount));
} else if (mode === 'cold-daily') {
  results = [await measure(endpoints[0], 1)];
} else if (mode === 'cold-regional-batch') {
  results = [await measure(endpoints[2], 1)];
} else {
  results = [await measure(endpoints[2], concurrency, concurrency)];
}

process.stdout.write(`${JSON.stringify({
  baseUrl,
  mode,
  warmupCount: mode === 'warm' ? warmupCount : 0,
  percentile: 'nearest-rank p95',
  results,
}, null, 2)}\n`);

if (results.some(result => result.errors > 0)) process.exitCode = 1;
