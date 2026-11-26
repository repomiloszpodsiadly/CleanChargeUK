export type EnergyDataStatus = 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE';
export type WindowStatus = 'AVAILABLE' | 'NO_WINDOW';

export interface EnergyRegion {
  id: number;
  name: string;
}

export interface FuelShare {
  fuel: string;
  percentage: number;
}

export interface DailyEnergyMixDay {
  date: string;
  expectedSlots: number;
  validSlots: number;
  coveragePercentage: number;
  status: EnergyDataStatus;
  mix: FuelShare[];
  cleanEnergyPercentage: number | null;
}

export interface DailyEnergyResponse {
  source: string;
  asOf: string;
  regionId: number | null;
  currentStatus: EnergyDataStatus;
  currentMix: FuelShare[];
  currentCleanEnergyPercentage: number | null;
  days: DailyEnergyMixDay[];
}

export interface OptimalWindowResponse {
  source: string;
  region: string;
  regionId: number | null;
  asOf: string;
  hours: number;
  status: WindowStatus;
  start: string | null;
  end: string | null;
  averageCleanEnergyPercentage: number | null;
  expectedSlots: number;
  validSlots: number;
  coveragePercentage: number;
  coverageStatus: EnergyDataStatus;
}

export type ResourceState<T> =
  | { kind: 'connecting' }
  | { kind: 'loading' }
  | { kind: 'ready'; data: T }
  | { kind: 'partial'; data: T }
  | { kind: 'empty'; data: T }
  | { kind: 'error'; message: string };
