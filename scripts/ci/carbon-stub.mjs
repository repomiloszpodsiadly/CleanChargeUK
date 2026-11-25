import { createServer } from 'node:http';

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
      generationmix: [
        { fuel: 'wind', perc: 55 },
        { fuel: 'gas', perc: 45 },
      ],
    });
  }
  const envelope = regionId === undefined
    ? { data }
    : { data: { regionid: regionId, dnoregion: '', shortname: ({ 1: 'North Scotland', 2: 'South Scotland', 3: 'North West England', 4: 'North East England', 5: 'Yorkshire', 6: 'North Wales', 7: 'South Wales', 8: 'West Midlands', 9: 'East Midlands', 10: 'East England', 11: 'South West England', 12: 'South England', 13: 'London', 14: 'South East England', 15: 'England', 16: 'Scotland', 17: 'Wales' })[regionId] ?? 'England', data } };
  response.writeHead(200, { 'content-type': 'application/json' });
  response.end(JSON.stringify(envelope));
});

server.listen(1080, '0.0.0.0');
