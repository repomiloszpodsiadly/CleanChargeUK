import {
  CarbonIntensityValue,
  ForecastMetricMetadata,
  ForecastFreshness,
  EnergyDataStatus,
  EnergyForecastValues,
  RegionalEnergyForecastBatch,
} from '../../core/models/energy.model';
import { DNO_REGION_BY_ID } from './dno-region-catalog';

export interface ValidatedRegionalForecast {
  regionId: number;
  generation: ForecastMetricMetadata;
  intensity: ForecastMetricMetadata;
  slots: EnergyForecastValues[];
}

export interface ValidatedRegionalBatch {
  source: string;
  asOf: string;
  from: string;
  to: string;
  intervalMinutes: 30;
  timeline: string[];
  epochs: number[];
  regions: ReadonlyMap<number, ValidatedRegionalForecast>;
  missingRegionIds: number[];
  issues: string[];
  receivedAt: number;
}

const UTC_INSTANT = /^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?Z$/;
const SLOT_MS = 30 * 60 * 1000;
const STATUSES = new Set<EnergyDataStatus>(['COMPLETE', 'PARTIAL', 'UNAVAILABLE']);
const FRESHNESS = new Set<ForecastFreshness>(['FRESH', 'STALE']);

export class RegionalForecastValidationError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'RegionalForecastValidationError';
  }
}

export function validateRegionalForecastBatch(
  input: RegionalEnergyForecastBatch,
  receivedAt = Date.now(),
): ValidatedRegionalBatch {
  if (!isRecord(input) || input.intervalMinutes !== 30 || typeof input.source !== 'string' || !input.source.trim()) {
    throw new RegionalForecastValidationError('The regional forecast response has an unsupported shape.');
  }

  const timeline = input.timeline;
  if (!Array.isArray(timeline) || timeline.length < 1 || timeline.length > 96) {
    throw new RegionalForecastValidationError('The regional forecast timeline is empty or exceeds 48 hours.');
  }
  const epochs = timeline.map(parseUtcInstant);
  if (epochs.some((epoch) => epoch === null)) {
    throw new RegionalForecastValidationError('The regional forecast timeline contains an invalid UTC timestamp.');
  }
  const safeEpochs = epochs as number[];
  if (safeEpochs.some((epoch, index) => epoch % SLOT_MS !== 0
      || (index > 0 && epoch - safeEpochs[index - 1] !== SLOT_MS))) {
    throw new RegionalForecastValidationError('The regional forecast timeline is not ordered in half-hour intervals.');
  }
  const fromEpoch = parseUtcInstant(input.from);
  const toEpoch = parseUtcInstant(input.to);
  const asOfEpoch = parseUtcInstant(input.asOf);
  if (fromEpoch !== safeEpochs[0] || toEpoch !== safeEpochs.at(-1)! + SLOT_MS || asOfEpoch === null
      || fromEpoch < asOfEpoch || toEpoch > asOfEpoch + 48 * 60 * 60 * 1000) {
    throw new RegionalForecastValidationError('The regional forecast range does not match its timeline.');
  }
  if (!Array.isArray(input.regions)) {
    throw new RegionalForecastValidationError('The regional forecast response is missing its region list.');
  }

  const rows = new Map<number, unknown>();
  for (const row of input.regions) {
    if (!isRecord(row) || !Number.isInteger(row.regionId) || !DNO_REGION_BY_ID.has(row.regionId as number)) {
      throw new RegionalForecastValidationError('The regional forecast contains an unsupported region ID.');
    }
    const id = row.regionId as number;
    if (rows.has(id)) throw new RegionalForecastValidationError(`The regional forecast repeats region ${id}.`);
    rows.set(id, row);
  }

  const regions = new Map<number, ValidatedRegionalForecast>();
  const issues: string[] = [];
  for (const [id, rawRow] of rows) {
    const row = rawRow as Record<string, unknown>;
    if (!isMetadata(row['generation'], timeline.length) || !isMetadata(row['intensity'], timeline.length)
        || !Array.isArray(row['slots']) || row['slots'].length !== timeline.length) {
      issues.push(`${DNO_REGION_BY_ID.get(id)!.name} forecast was omitted because its data did not match the timeline.`);
      continue;
    }
    const slotIssues = { count: 0 };
    const slots = row['slots'].map((rawSlot) => sanitizeSlot(rawSlot, slotIssues));
    if (slotIssues.count > 0) issues.push(`${DNO_REGION_BY_ID.get(id)!.name} contains invalid metric values shown as unavailable.`);
    regions.set(id, {
      regionId: id,
      generation: row['generation'],
      intensity: row['intensity'],
      slots,
    });
  }

  const missingRegionIds = [...DNO_REGION_BY_ID.keys()].filter((id) => !regions.has(id));
  if (missingRegionIds.length > 0) issues.push(`${missingRegionIds.length} DNO region forecast${missingRegionIds.length === 1 ? ' is' : 's are'} missing.`);
  return {
    source: input.source,
    asOf: input.asOf,
    from: input.from,
    to: input.to,
    intervalMinutes: 30,
    timeline: [...timeline],
    epochs: safeEpochs,
    regions,
    missingRegionIds,
    issues,
    receivedAt,
  };
}

function sanitizeSlot(input: unknown, issues: { count: number }): EnergyForecastValues {
  if (!isRecord(input)) {
    issues.count++;
    return { cleanEnergyPercentage: null, carbonIntensity: null };
  }
  let cleanEnergyPercentage: number | null = null;
  const rawClean = input['cleanEnergyPercentage'];
  if (rawClean === null) {
    cleanEnergyPercentage = null;
  } else if (isFiniteNumber(rawClean) && rawClean >= 0 && rawClean <= 100) {
    cleanEnergyPercentage = rawClean;
  } else {
    issues.count++;
  }

  let carbonIntensity: CarbonIntensityValue | null = null;
  const rawIntensity = input['carbonIntensity'];
  if (rawIntensity === null) {
    carbonIntensity = null;
  } else if (isRecord(rawIntensity) && rawIntensity['unit'] === 'gCO2/kWh'
      && isNullableNonNegative(rawIntensity['forecast']) && isNullableNonNegative(rawIntensity['actual'])) {
    carbonIntensity = {
      forecast: rawIntensity['forecast'],
      actual: rawIntensity['actual'],
      unit: 'gCO2/kWh',
    };
  } else {
    issues.count++;
  }
  return { cleanEnergyPercentage, carbonIntensity };
}

function isMetadata(value: unknown, timelineLength: number): value is ForecastMetricMetadata {
  if (!isRecord(value)) return false;
  const expectedSlots = value['expectedSlots'];
  const validSlots = value['validSlots'];
  const coverage = value['coveragePercentage'];
  const status = value['status'];
  const fetchedAt = value['fetchedAt'];
  const publishedAt = value['publishedAt'];
  const freshness = value['freshness'];
  return expectedSlots === timelineLength
    && Number.isInteger(validSlots)
    && (validSlots as number) >= 0
    && (validSlots as number) <= timelineLength
    && isFiniteNumber(coverage)
    && coverage >= 0
    && coverage <= 100
    && typeof status === 'string'
    && STATUSES.has(status as EnergyDataStatus)
    && (fetchedAt === null || parseUtcInstant(fetchedAt) !== null)
    && (publishedAt === null || parseUtcInstant(publishedAt) !== null)
    && (freshness === null || (typeof freshness === 'string' && FRESHNESS.has(freshness as ForecastFreshness)));
}

function parseUtcInstant(value: unknown): number | null {
  if (typeof value !== 'string' || !UTC_INSTANT.test(value)) return null;
  const epoch = Date.parse(value);
  return Number.isFinite(epoch) ? epoch : null;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function isFiniteNumber(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

function isNullableNonNegative(value: unknown): value is number | null {
  return value === null || (isFiniteNumber(value) && value >= 0);
}
