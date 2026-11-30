import type {
  CreateReservationRequest,
  Reservation,
} from '../../core/models/charging.model';

export function isReservationUpcoming(reservation: Reservation, now: number): boolean {
  return Date.parse(reservation.endAt) > now;
}

export function countUpcomingReservations(reservations: readonly Reservation[], now: number): number {
  return reservations.filter((reservation) => isReservationUpcoming(reservation, now)).length;
}

export function findMatchingReservation(
  request: CreateReservationRequest,
  records: readonly Reservation[],
): Reservation | undefined {
  const startAt = Date.parse(request.startAt);
  const endAt = startAt + request.durationHours * 60 * 60 * 1000;
  const matching = records.filter((item) => item.chargerId === request.chargerId
    && Date.parse(item.startAt) === startAt && Date.parse(item.endAt) === endAt);
  return matching[0];
}

export function mergeReservations(
  existing: readonly Reservation[],
  incoming: readonly Reservation[],
): Reservation[] {
  const byId = new Map(existing.map((reservation) => [reservation.id, reservation]));
  for (const reservation of incoming) byId.set(reservation.id, reservation);
  return [...byId.values()].sort((left, right) => Date.parse(left.startAt) - Date.parse(right.startAt)
    || left.id.localeCompare(right.id));
}

export function hasOwnReservationInterval(
  reservations: readonly Reservation[],
  chargerId: string,
  startAt: string,
  endAt: string,
): boolean {
  return reservations.some((reservation) => reservation.chargerId === chargerId
    && Date.parse(reservation.startAt) === Date.parse(startAt)
    && Date.parse(reservation.endAt) === Date.parse(endAt));
}
