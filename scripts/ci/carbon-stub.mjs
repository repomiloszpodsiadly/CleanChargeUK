import { createServer } from 'node:http';

const GENERATION_MIX = Object.freeze([
  { fuel: 'biomass', perc: 0 },
  { fuel: 'coal', perc: 0 },
  { fuel: 'imports', perc: 0 },
  { fuel: 'gas', perc: 45 },
  { fuel: 'nuclear', perc: 0 },
  { fuel: 'other', perc: 0 },
  { fuel: 'hydro', perc: 0 },
  { fuel: 'solar', perc: 0 },
  { fuel: 'wind', perc: 55 },
]);

function intensity(at, regionId = 0) {
  return {
    forecast: 140 + regionId,
    actual: 120 + regionId,
    index: 'moderate',
  };
}

function interval(from, regionId = 0) {
  return {
    from: new Date(from).toISOString(),
    to: new Date(from + 30 * 60 * 1000).toISOString(),
    generationmix: GENERATION_MIX,
    intensity: intensity(from, regionId),
  };
}

function region(regionId, data) {
  return {
    regionid: regionId,
    dnoregion: regionId === 6 ? 'SP Manweb' : `DNO ${regionId}`,
    shortname: regionId === 6 ? 'North Wales & Merseyside' : `Region ${regionId}`,
    data,
  };
}

const server = createServer((request, response) => {
  const segments = (request.url ?? '').split('?')[0].split('/').filter(Boolean).map(decodeURIComponent);
  let fromIndex;
  let endpoint;
  let regionId;

  if (segments[0] === 'generation' && segments.length === 3) {
    fromIndex = 1;
    endpoint = 'generation';
  } else if (segments[0] === 'intensity' && segments.length === 3) {
    fromIndex = 1;
    endpoint = 'intensity';
  } else if (segments[0] === 'regional' && segments[1] === 'intensity') {
    fromIndex = 2;
    endpoint = 'regional';
    const regionIndex = segments.indexOf('regionid');
    if (regionIndex >= 0) {
      regionId = Number(segments[regionIndex + 1]);
      if (!Number.isInteger(regionId) || regionId < 1 || regionId > 14) {
        response.writeHead(404).end();
        return;
      }
    }
  } else {
    response.writeHead(404).end();
    return;
  }

  console.log(JSON.stringify({ upstream: 'carbon-intensity-stub', endpoint }));

  const from = Date.parse(segments[fromIndex]);
  const to = Date.parse(segments[fromIndex + 1]);
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from) {
    response.writeHead(400).end();
    return;
  }

  const data = [];
  const partialRegionSlot = Math.ceil(Date.now() / (30 * 60 * 1000)) * (30 * 60 * 1000)
    + 30 * 60 * 1000;
  for (let at = from; at < to; at += 30 * 60 * 1000) {
    const row = interval(at, regionId ?? 0);
    if (endpoint === 'generation') {
      data.push({ from: row.from, to: row.to, generationmix: row.generationmix });
    } else if (endpoint === 'intensity') {
      data.push({ from: row.from, to: row.to, intensity: row.intensity });
    } else if (regionId !== undefined) {
      data.push({ from: row.from, to: row.to, generationmix: row.generationmix, intensity: row.intensity });
    } else {
      const regions = Array.from({ length: 14 }, (_, index) => index + 1)
        .filter(id => !(id === 14 && at === partialRegionSlot))
        .map(id => ({
          regionid: id,
          dnoregion: id === 6 ? 'SP Manweb' : `DNO ${id}`,
          shortname: id === 6 ? 'North Wales & Merseyside' : `Region ${id}`,
          generationmix: GENERATION_MIX,
          intensity: intensity(at, id),
        }));
      data.push({ from: row.from, to: row.to, regions });
    }
  }

  const envelope = endpoint === 'regional' && regionId !== undefined
    ? { data: region(regionId, data) }
    : { data };
  response.writeHead(200, { 'content-type': 'application/json' });
  response.end(JSON.stringify(envelope));
});

server.listen(1080, '0.0.0.0');
