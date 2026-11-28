import {
  addCalendarDays,
  formatLondonClock,
  formatLondonInstant,
  halfHourSnapshotEnd,
  londonDateBounds,
  londonDateKey,
  londonDateTimeInputParts,
  londonWallTimeCandidates,
  nextLondonMidnight,
} from './london-time';

describe('London time helpers', () => {
  it('distinguishes the repeated autumn hour with GMT and BST', () => {
    const before = formatLondonInstant('2025-10-26T00:30:00Z');
    const after = formatLondonInstant('2025-10-26T01:30:00Z');

    expect(before).toContain('01:30');
    expect(before).toContain('BST');
    expect(after).toContain('01:30');
    expect(after).toContain('GMT');
    expect(before).not.toBe(after);
  });

  it('formats the spring clock change in London time', () => {
    expect(formatLondonInstant('2025-03-30T00:30:00Z')).toContain('00:30 GMT');
    expect(formatLondonInstant('2025-03-30T01:30:00Z')).toContain('02:30 BST');
  });

  it('uses London calendar dates independently of the browser timezone', () => {
    expect(londonDateKey('2025-07-01T23:30:00Z')).toBe('2025-07-02');
    expect(londonDateKey('2025-01-01T23:30:00Z')).toBe('2025-01-01');
    expect(addCalendarDays('2025-03-29', 1)).toBe('2025-03-30');
    expect(addCalendarDays('2025-10-25', 1)).toBe('2025-10-26');
  });

  it('builds 23-hour and 25-hour London calendar days from local midnights', () => {
    expect(londonDateBounds('2025-03-30')).toEqual({
      from: '2025-03-30T00:00:00.000Z', to: '2025-03-30T23:00:00.000Z', elapsedHours: 23,
    });
    expect(londonDateBounds('2025-10-26')).toEqual({
      from: '2025-10-25T23:00:00.000Z', to: '2025-10-27T00:00:00.000Z', elapsedHours: 25,
    });
  });

  it('rejects nonexistent spring wall times and returns both autumn occurrences with offsets', () => {
    expect(londonWallTimeCandidates('2025-03-30', '01:30')).toEqual([]);
    expect(londonWallTimeCandidates('2025-10-26', '01:30')).toEqual([
      { instant: '2025-10-26T00:30:00.000Z', offsetLabel: 'BST' },
      { instant: '2025-10-26T01:30:00.000Z', offsetLabel: 'GMT' },
    ]);
    expect(londonWallTimeCandidates('2025-02-30', '12:00')).toEqual([]);
    expect(londonWallTimeCandidates('2025-01-01', '24:00')).toEqual([]);
  });

  it('round trips London clock labels with the correct occurrence offset', () => {
    expect(formatLondonClock('2025-10-26T00:30:00Z')).toBe('01:30 BST');
    expect(formatLondonClock('2025-10-26T01:30:00Z')).toBe('01:30 GMT');
    expect(londonDateTimeInputParts('2025-10-26T01:30:00Z')).toEqual({
      date: '2025-10-26', time: '01:30', offsetLabel: 'GMT',
    });
  });

  it('expires half-hour snapshots at the next exact UTC slot boundary', () => {
    expect(halfHourSnapshotEnd('2030-01-01T10:00:00Z')).toBe(Date.parse('2030-01-01T10:30:00Z'));
    expect(halfHourSnapshotEnd('2030-01-01T10:29:59.999Z')).toBe(Date.parse('2030-01-01T10:30:00Z'));
    expect(halfHourSnapshotEnd('2030-01-01T10:30:00Z')).toBe(Date.parse('2030-01-01T11:00:00Z'));
    expect(halfHourSnapshotEnd('invalid')).toBeNull();
  });

  it('finds the next London midnight across GMT/BST changes', () => {
    expect(nextLondonMidnight(Date.parse('2025-03-29T23:00:00Z')))
      .toBe(Date.parse('2025-03-30T00:00:00Z'));
    expect(nextLondonMidnight(Date.parse('2025-03-30T22:30:00Z')))
      .toBe(Date.parse('2025-03-30T23:00:00Z'));
    expect(nextLondonMidnight(Date.parse('2025-10-25T22:30:00Z')))
      .toBe(Date.parse('2025-10-25T23:00:00Z'));
    expect(nextLondonMidnight(Date.parse('2025-10-26T23:30:00Z')))
      .toBe(Date.parse('2025-10-27T00:00:00Z'));
  });

  it('rejects malformed instants and impossible calendar dates', () => {
    expect(formatLondonInstant('2025-02-30T12:00:00Z')).toBe('Unknown time');
    expect(londonDateKey('not-an-instant')).toBeNull();
    expect(addCalendarDays('2025-02-30', 1)).toBeNull();
  });
});
