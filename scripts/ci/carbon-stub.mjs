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

const server = createServer((request, response) => {
  const segments = (request.url ?? '').split('?')[0].split('/').filter(Boolean).map(decodeURIComponent);
  let fromIndex;
  let regionId;
  if (segments[0] === 'generation') {
    fromIndex = 1;
  } else if (segments[0] === 'regional' && segments[1] === 'intensity') {
    fromIndex = 2;
    const regionIndex = segments.indexOf('regionid');
    regionId = Number(segments[regionIndex + 1]);
    if (regionIndex < 0 || regionId !== 6) {
      response.writeHead(404).end();
      return;
    }
  } else {
    response.writeHead(404).end();
    return;
  }

  const from = Date.parse(segments[fromIndex]);
  const to = Date.parse(segments[fromIndex + 1]);
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from) {
    response.writeHead(400).end();
    return;
  }

  const data = [];
  for (let at = from; at < to; at += 30 * 60 * 1000) {
    data.push({
      from: new Date(at).toISOString(),
      to: new Date(at + 30 * 60 * 1000).toISOString(),
      generationmix: GENERATION_MIX,
    });
  }
  const envelope = regionId === undefined
    ? { data }
    : { data: { regionid: 6, dnoregion: 'SP Manweb', shortname: 'North Wales & Merseyside', data } };
  response.writeHead(200, { 'content-type': 'application/json' });
  response.end(JSON.stringify(envelope));
});

server.listen(1080, '0.0.0.0');
