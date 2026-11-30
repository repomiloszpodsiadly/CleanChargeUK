import { CreateReservationRequest, Reservation } from '../../core/models/charging.model';
import {
  countUpcomingReservations,
  findMatchingReservation,
  hasOwnReservationInterval,
  mergeReservations,
} from './reservation-history';

describe('reservation history calculations', () => {
  const confirmed: Reservation = {
    id: 'reservation-1',
    chargerId: 'charger-1',
    chargerName: 'Charger One',
    startAt: '2030-01-01T10:00:00Z',
    endAt: '2030-01-01T11:00:00Z',
    durationHours: 1,
    createdAt: '2029-12-01T10:00:00Z',
  };
  const request: CreateReservationRequest = {
    chargerId: confirmed.chargerId,
    startAt: confirmed.startAt,
    durationHours: confirmed.durationHours,
  };

  it('deduplicates by id, prefers incoming records and sorts deterministically', () => {
    const updated = { ...confirmed, chargerName: 'Updated Charger' };
    const earlier = { ...confirmed, id: 'reservation-0', startAt: '2030-01-01T09:00:00Z' };

    expect(mergeReservations([confirmed], [updated, earlier])).toEqual([earlier, updated]);
  });

  it('matches exact reservations, counts upcoming records and finds owned intervals', () => {
    expect(findMatchingReservation(request, [confirmed])).toEqual(confirmed);
    expect(countUpcomingReservations([confirmed], Date.parse('2030-01-01T10:30:00Z'))).toBe(1);
    expect(hasOwnReservationInterval([confirmed], confirmed.chargerId, confirmed.startAt, confirmed.endAt)).toBe(true);
  });
});
