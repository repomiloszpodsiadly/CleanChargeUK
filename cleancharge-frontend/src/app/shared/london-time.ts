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
