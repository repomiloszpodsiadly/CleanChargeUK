export type EnergyDataStatus = 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE';
export type WindowStatus = 'AVAILABLE' | 'NO_WINDOW';
export type ForecastFreshness = 'FRESH' | 'STALE';

export interface MetricProvenance {
  fetchedAt: string;
  publishedAt: string | null;
}

export interface ForecastMetricMetadata {
  expectedSlots: number;
  validSlots: number;
  coveragePercentage: number;
  status: EnergyDataStatus;
  fetchedAt: string | null;
  publishedAt: string | null;
  freshness: ForecastFreshness | null;
}

export interface CarbonIntensityValue {
  forecast: number | null;
  actual: number | null;
  unit: 'gCO2/kWh';
}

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
  freshness: ForecastFreshness | null;
  generationProvenance: MetricProvenance | null;
  intensityProvenance: MetricProvenance | null;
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
  freshness: ForecastFreshness | null;
  generationProvenance: MetricProvenance | null;
  intensityProvenance: MetricProvenance | null;
}

export interface EnergyForecastSlot {
  from: string;
  to: string;
  cleanEnergyPercentage: number | null;
  carbonIntensity: CarbonIntensityValue | null;
}

export interface EnergyForecastResponse {
  regionId: number | null;
  source: string;
  asOf: string;
  from: string;
  to: string;
  intervalMinutes: 30;
  generation: ForecastMetricMetadata;
  intensity: ForecastMetricMetadata;
  slots: EnergyForecastSlot[];
}

export interface EnergyForecastValues {
  cleanEnergyPercentage: number | null;
  carbonIntensity: CarbonIntensityValue | null;
}

export interface RegionalEnergyForecast {
  regionId: number;
  generation: ForecastMetricMetadata;
  intensity: ForecastMetricMetadata;
  slots: EnergyForecastValues[];
}

export interface RegionalEnergyForecastBatch {
  source: string;
  asOf: string;
  from: string;
  to: string;
  intervalMinutes: 30;
  timeline: string[];
  regions: RegionalEnergyForecast[];
}

export type ResourceState<T> =
  | { kind: 'connecting' }
  | { kind: 'loading' }
  | { kind: 'ready'; data: T }
  | { kind: 'partial'; data: T }
  | { kind: 'empty'; data: T }
  | { kind: 'error'; message: string };
