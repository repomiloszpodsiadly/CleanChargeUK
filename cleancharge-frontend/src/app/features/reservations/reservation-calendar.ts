import type { ChargerAvailability } from '../../core/models/charging.model';
import { formatLondonClock } from '../../shared/london-time';

export type SlotState = 'free' | 'busy' | 'unknown';

export interface CalendarSlot {
  instant: string;
  label: string;
  state: SlotState;
  past: boolean;
}

interface DateBounds {
  from: string;
  to: string;
}

export function reservationEndAt(startAt: string | null, durationHours: number): string | null {
  const start = startAt === null ? NaN : Date.parse(startAt);
  if (!Number.isFinite(start) || !Number.isInteger(durationHours) || durationHours < 1 || durationHours > 6) return null;
  return new Date(start + durationHours * 60 * 60 * 1000).toISOString();
}

export function intervalState(
  availability: ChargerAvailability | null,
  startAt: string,
  endAt: string,
): SlotState {
  if (!availability) return 'unknown';
  const start = Date.parse(startAt);
  const end = Date.parse(endAt);
  if (start < Date.parse(availability.from) || end > Date.parse(availability.to)) return 'unknown';
  return availability.busy.some((busy) => Date.parse(busy.startAt) < end && Date.parse(busy.endAt) > start)
    ? 'busy'
    : 'free';
}

export function createCalendarSlots(
  bounds: DateBounds | null,
  durationHours: number,
  availability: ChargerAvailability | null,
  now: number,
): CalendarSlot[] {
  if (bounds === null) return [];
  const from = Date.parse(bounds.from);
  const to = Date.parse(bounds.to);
  const slots: CalendarSlot[] = [];
  for (let start = from; start < to; start += 30 * 60 * 1000) {
    const instant = new Date(start).toISOString();
    const end = new Date(start + durationHours * 60 * 60 * 1000).toISOString();
    slots.push({
      instant,
      label: formatLondonClock(instant),
      state: intervalState(availability, instant, end),
      past: start < now,
    });
  }
  return slots;
}
