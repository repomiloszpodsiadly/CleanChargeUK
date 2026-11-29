const LONDON_TIME_ZONE = 'Europe/London';
const ISO_INSTANT = /^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d(?::[0-5]\d(?:\.\d{1,9})?)?(?:Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)$/;

const londonInstantFormatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: LONDON_TIME_ZONE,
  weekday: 'short',
  day: '2-digit',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
  timeZoneName: 'short',
});

const londonDatePartsFormatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: LONDON_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});

const londonDateTimePartsFormatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: LONDON_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
});

const londonClockFormatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: LONDON_TIME_ZONE,
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
  timeZoneName: 'short',
});

const londonWallPartsFormatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: LONDON_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
});

export interface LondonWallTimeCandidate {
  instant: string;
  offsetLabel: string;
}

export interface LondonDateBounds {
  from: string;
  to: string;
  elapsedHours: number;
}

export function formatLondonInstant(value: string | null): string {
  if (value === null) return '';
  const epoch = parseInstant(value);
  if (epoch === null) return 'Unknown time';
  return londonInstantFormatter.format(new Date(epoch));
}

export function londonDateKey(value: string): string | null {
  const epoch = parseInstant(value);
  if (epoch === null) return null;
  const parts = londonDatePartsFormatter.formatToParts(new Date(epoch));
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((item) => item.type === type)?.value ?? '';
  return `${part('year')}-${part('month')}-${part('day')}`;
}

export function parseLondonInstant(value: string | null): number | null {
  return value === null ? null : parseInstant(value);
}

export function halfHourSnapshotEnd(value: string | null): number | null {
  const epoch = parseLondonInstant(value);
  if (epoch === null) return null;
  const halfHourMs = 30 * 60 * 1000;
  return (Math.floor(epoch / halfHourMs) + 1) * halfHourMs;
}

export function formatLondonClock(value: string): string {
  const epoch = parseInstant(value);
  if (epoch === null) return 'Unknown time';
  const parts = londonClockFormatter.formatToParts(new Date(epoch));
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((item) => item.type === type)?.value ?? '';
  return `${part('hour')}:${part('minute')} ${part('timeZoneName')}`.trim();
}

export function londonWallTimeCandidates(date: string, time: string): LondonWallTimeCandidate[] {
  if (addCalendarDays(date, 0) === null || !/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(time)) return [];
  const [year, month, day] = date.split('-').map(Number);
  const [hour, minute] = time.split(':').map(Number);
  const wallAsUtc = new Date(0);
  wallAsUtc.setUTCFullYear(year, month - 1, day);
  wallAsUtc.setUTCHours(hour, minute, 0, 0);
  const wallEpoch = wallAsUtc.getTime();
  const offsets = new Set<number>();
  for (const hours of [-36, -24, -12, -6, 0, 6, 12, 24, 36]) {
    offsets.add(londonOffsetAt(wallEpoch + hours * 60 * 60 * 1000));
  }

  const candidates = [...offsets]
    .map((offset) => wallEpoch - offset)
    .filter((epoch) => {
      const parts = londonWallPartsFormatter.formatToParts(new Date(epoch));
      const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((item) => item.type === type)?.value ?? '';
      return part('year') === date.slice(0, 4)
        && part('month') === date.slice(5, 7)
        && part('day') === date.slice(8, 10)
        && part('hour') === String(hour).padStart(2, '0')
        && part('minute') === String(minute).padStart(2, '0')
        && part('second') === '00';
    })
    .sort((left, right) => left - right);

  return candidates.map((epoch) => ({
    instant: new Date(epoch).toISOString(),
    offsetLabel: londonClockFormatter.formatToParts(new Date(epoch))
      .find((part) => part.type === 'timeZoneName')?.value ?? 'London time',
  }));
}

export function londonDateBounds(date: string): LondonDateBounds | null {
  const nextDate = addCalendarDays(date, 1);
  if (nextDate === null) return null;
  const from = londonWallTimeCandidates(date, '00:00')[0]?.instant;
  const to = londonWallTimeCandidates(nextDate, '00:00')[0]?.instant;
  if (from === undefined || to === undefined) return null;
  const elapsedHours = (Date.parse(to) - Date.parse(from)) / (60 * 60 * 1000);
  if (![23, 24, 25].includes(elapsedHours)) return null;
  return { from, to, elapsedHours };
}

export function londonDateTimeInputParts(value: string): { date: string; time: string; offsetLabel: string } | null {
  const epoch = parseInstant(value);
  if (epoch === null) return null;
  const parts = londonDateTimePartsFormatter.formatToParts(new Date(epoch));
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((item) => item.type === type)?.value ?? '';
  const clock = londonClockFormatter.formatToParts(new Date(epoch));
  const offsetLabel = clock.find((item) => item.type === 'timeZoneName')?.value ?? '';
  return { date: `${part('year')}-${part('month')}-${part('day')}`, time: `${part('hour')}:${part('minute')}`, offsetLabel };
}

export function nextLondonMidnight(afterEpoch: number): number | null {
  if (!Number.isFinite(afterEpoch)) return null;
  const today = londonDateKey(new Date(afterEpoch).toISOString());
  const tomorrow = today === null ? null : addCalendarDays(today, 1);
  if (tomorrow === null) return null;

  const utcMidnight = parseInstant(`${tomorrow}T00:00:00Z`);
  if (utcMidnight === null) return null;
  const firstCandidate = utcMidnight - londonOffsetAt(utcMidnight);
  const candidate = utcMidnight - londonOffsetAt(firstCandidate);
  return candidate > afterEpoch ? candidate : null;
}

export function addCalendarDays(date: string, days: number): string | null {
  if (!Number.isInteger(days) || !/^\d{4}-\d{2}-\d{2}$/.test(date)) return null;
  const [year, month, day] = date.split('-').map(Number);
  const dateAtUtc = new Date(0);
  dateAtUtc.setUTCHours(0, 0, 0, 0);
  dateAtUtc.setUTCFullYear(year, month - 1, day);
  if (dateAtUtc.toISOString().slice(0, 10) !== date) return null;
  dateAtUtc.setUTCDate(dateAtUtc.getUTCDate() + days);
  return dateAtUtc.toISOString().slice(0, 10);
}

function parseInstant(value: string): number | null {
  if (!ISO_INSTANT.test(value) || addCalendarDays(value.slice(0, 10), 0) === null) return null;
  const epoch = Date.parse(value);
  return Number.isFinite(epoch) ? epoch : null;
}

function londonOffsetAt(epoch: number): number {
  const parts = londonDateTimePartsFormatter.formatToParts(new Date(epoch));
  const part = (type: Intl.DateTimeFormatPartTypes) => Number(parts.find((item) => item.type === type)?.value ?? 0);
  const localAsUtc = new Date(0);
  localAsUtc.setUTCFullYear(part('year'), part('month') - 1, part('day'));
  localAsUtc.setUTCHours(part('hour'), part('minute'), part('second'), 0);
  return Math.round((localAsUtc.getTime() - epoch) / 60_000) * 60_000;
}
