export type ChargingConnector = 'TYPE_2' | 'CCS2';
export type ChargingType = 'AC' | 'DC';

export interface Charger {
  id: string;
  name: string;
  locality: string;
  regionId: number;
  latitude: number;
  longitude: number;
  powerKw: number;
  connector: ChargingConnector;
  chargingType: ChargingType;
  source: 'DEMO';
  active: boolean;
}

export interface ChargerCatalogResponse {
  chargers: Charger[];
}

export interface BusyInterval {
  startAt: string;
  endAt: string;
}

export interface ChargerAvailability {
  chargerId: string;
  from: string;
  to: string;
  busy: BusyInterval[];
  asOf: string;
}

export interface Reservation {
  id: string;
  chargerId: string;
  chargerName: string;
  startAt: string;
  endAt: string;
  durationHours: number;
  createdAt: string;
}

export interface ReservationPage {
  items: Reservation[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface CreateReservationRequest {
  chargerId: string;
  startAt: string;
  durationHours: number;
}
