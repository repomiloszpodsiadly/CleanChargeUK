import { DNO_CITIES } from './dno-city-catalog';
import type { DnoCity } from './dno-city-catalog';
import { DNO_REGIONS, displayNameForRegion } from './dno-region-catalog';

export interface MapSearchResult {
  key: string;
  kind: 'city' | 'region';
  label: string;
  context: string;
  regionId: number;
  city?: DnoCity;
}

function normalizeSearchText(value: string): string {
  return value.trim().normalize('NFD').replace(/\p{Diacritic}/gu, '').toLocaleLowerCase('en-GB');
}

export function searchRegionalLocations(queryText: string): MapSearchResult[] {
  const query = normalizeSearchText(queryText);
  if (query.length === 0) return [];
  const cities: MapSearchResult[] = DNO_CITIES
    .filter((city) => [city.name, ...(city.aliases ?? [])].some((term) => normalizeSearchText(term).includes(query)))
    .map((city) => ({
      key: `city:${city.key}`,
      kind: 'city',
      label: city.name,
      context: `DNO ${city.regionId} · ${displayNameForRegion(city.regionId)}`,
      regionId: city.regionId,
      city,
    }));
  const regions: MapSearchResult[] = DNO_REGIONS
    .filter((region) => [region.name, region.shortName, displayNameForRegion(region.id)]
      .some((term) => normalizeSearchText(term).includes(query)))
    .map((region) => ({
      key: `region:${region.id}`,
      kind: 'region',
      label: displayNameForRegion(region.id),
      context: `DNO region ${region.id}`,
      regionId: region.id,
    }));
  return [...cities, ...regions].slice(0, 12);
}
