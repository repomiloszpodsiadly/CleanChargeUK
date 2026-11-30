import type { ParamMap } from '@angular/router';

import { DNO_REGION_BY_ID, displayNameForRegion } from '../explore/dno-region-catalog';
import { londonDateTimeInputParts, parseLondonInstant } from '../../shared/london-time';

export interface PlannerHandoff {
  regionId: number | null;
  scopeLabel: string;
  coverageStatus: 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE' | 'UNKNOWN';
  freshness: 'FRESH' | 'STALE' | 'UNKNOWN';
  valid: boolean;
}

export interface PlannerHandoffSelection {
  handoff: PlannerHandoff;
  error: string | null;
  durationHours: number | null;
  selectedStartAt: string | null;
  dateTimeParts: ReturnType<typeof londonDateTimeInputParts>;
}

export function parsePlannerHandoff(params: ParamMap, now: number): PlannerHandoffSelection {
  const regionValue = params.get('regionId');
  const numericRegion = regionValue === null ? null : Number(regionValue);
  const regionValid = regionValue === null
    || (Number.isInteger(numericRegion) && numericRegion !== null && DNO_REGION_BY_ID.has(numericRegion));
  const regionId = regionValid ? numericRegion : null;
  const coverageValue = params.get('coverageStatus');
  const coverageStatus: PlannerHandoff['coverageStatus'] = coverageValue === 'COMPLETE' || coverageValue === 'PARTIAL' || coverageValue === 'UNAVAILABLE'
    ? coverageValue : 'UNKNOWN';
  const freshnessValue = params.get('freshness');
  const freshness: PlannerHandoff['freshness'] = freshnessValue === 'FRESH' || freshnessValue === 'STALE'
    ? freshnessValue : 'UNKNOWN';
  const parsedStart = parseLondonInstant(params.get('startAt'));
  const durationValue = params.get('durationHours');
  const durationValid = durationValue !== null && /^[1-6]$/.test(durationValue);
  const durationHours = durationValid ? Number(durationValue) : null;
  let error: string | null = null;

  if (params.get('windowStatus') !== 'AVAILABLE') {
    error = 'The linked planner result is not a current available window. Choose a time manually.';
  } else if (!regionValid) {
    error = 'The planner region in this link is invalid. Choose a charger and time manually.';
  } else if (!durationValid) {
    error = 'The linked planner duration is invalid. Choose a duration from 1 to 6 hours.';
  } else if (coverageStatus === 'UNAVAILABLE') {
    error = 'The planner had no usable forecast coverage. Choose a time manually.';
  } else if (parsedStart === null) {
    error = 'The linked planner start time is invalid. Choose a time manually.';
  } else if (parsedStart <= now) {
    error = 'The linked planner window has passed. Choose a new future time; it was not shifted automatically.';
  }

  const valid = error === null;
  const dateTimeParts = valid && parsedStart !== null
    ? londonDateTimeInputParts(new Date(parsedStart).toISOString())
    : null;
  return {
    handoff: {
      regionId,
      scopeLabel: regionId === null ? 'Great Britain national' : displayNameForRegion(regionId),
      coverageStatus,
      freshness,
      valid,
    },
    error,
    durationHours,
    selectedStartAt: dateTimeParts === null || parsedStart === null
      ? null
      : new Date(parsedStart).toISOString(),
    dateTimeParts,
  };
}
