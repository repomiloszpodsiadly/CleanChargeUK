import { ChargerAvailability } from '../../core/models/charging.model';
import { createCalendarSlots, intervalState, reservationEndAt } from './reservation-calendar';

describe('reservation calendar calculations', () => {
  const availability: ChargerAvailability = {
    chargerId: 'charger-1',
    from: '2030-01-01T00:00:00Z',
    to: '2030-01-01T02:00:00Z',
    busy: [{ startAt: '2030-01-01T00:30:00Z', endAt: '2030-01-01T01:00:00Z' }],
    asOf: '2030-01-01T00:00:00Z',
  };

  it('keeps availability bounds and interval overlap semantics', () => {
    expect(intervalState(availability, '2029-12-31T23:30:00Z', '2030-01-01T00:00:00Z')).toBe('unknown');
    expect(intervalState(availability, '2030-01-01T00:00:00Z', '2030-01-01T00:30:00Z')).toBe('free');
    expect(intervalState(availability, '2030-01-01T00:45:00Z', '2030-01-01T01:15:00Z')).toBe('busy');
    expect(intervalState(null, '2030-01-01T00:00:00Z', '2030-01-01T01:00:00Z')).toBe('unknown');
  });

  it('builds half-hour slots and validates reservation duration', () => {
    const slots = createCalendarSlots(
      { from: availability.from, to: '2030-01-01T01:00:00Z' },
      1,
      availability,
      Date.parse('2030-01-01T00:15:00Z'),
    );

    expect(slots.map((slot) => [slot.instant, slot.state, slot.past])).toEqual([
      ['2030-01-01T00:00:00.000Z', 'busy', true],
      ['2030-01-01T00:30:00.000Z', 'busy', false],
    ]);
    expect(reservationEndAt('2030-01-01T00:00:00Z', 2)).toBe('2030-01-01T02:00:00.000Z');
    expect(reservationEndAt('2030-01-01T00:00:00Z', 0)).toBeNull();
  });
});
