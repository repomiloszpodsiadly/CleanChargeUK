import type { Feature, FeatureCollection, Point } from 'geojson';

import type { Charger } from '../../core/models/charging.model';
import type { DnoCity } from './dno-city-catalog';
import { displayNameForRegion } from './dno-region-catalog';
import type { EnergyMapMetric } from './map-palette';
import type { RegionGeometryCollection } from './regional-map-geometry';

interface RegionLabelValue {
  id: number;
  value: number | null;
}

export function createChargerFeatureCollection(
  chargers: readonly Charger[],
  selectedChargerId: string | null,
): FeatureCollection<Point> {
  const features: Feature<Point>[] = chargers.map((charger) => ({
    type: 'Feature',
    id: charger.id,
    geometry: { type: 'Point', coordinates: [charger.longitude, charger.latitude] },
    properties: {
      chargerId: charger.id,
      selected: charger.id === selectedChargerId,
      name: charger.name,
    },
  }));
  return { type: 'FeatureCollection', features };
}

export function createRegionalLabelFeatureCollection(
  geometry: RegionGeometryCollection,
  regions: readonly { id: number; shortName: string }[],
  regionValues: readonly RegionLabelValue[],
  metric: EnergyMapMetric,
): FeatureCollection<Point> {
  const features: Feature<Point>[] = geometry.features.map((feature) => {
    const region = regions.find((candidate) => candidate.id === feature.properties.regionId);
    const name = region?.shortName ?? feature.properties.name;
    const value = regionValues.find((item) => item.id === feature.properties.regionId)?.value ?? null;
    const label = value === null ? '—' : metric === 'clean' ? `${Math.round(value)}%` : `${Math.round(value)}`;
    return {
      type: 'Feature',
      id: feature.properties.regionId,
      geometry: { type: 'Point', coordinates: feature.properties.labelPoint },
      properties: {
        regionId: feature.properties.regionId,
        shortName: name,
        labelText: `${name} · ${label}`,
        fullLabelText: `${displayNameForRegion(feature.properties.regionId)} · ${label}`,
      },
    };
  });
  return { type: 'FeatureCollection', features };
}

export function createSelectedCityFeatureCollection(city: DnoCity | null): FeatureCollection<Point> {
  const features: Feature<Point>[] = city === null ? [] : [{
    type: 'Feature',
    id: city.key,
    geometry: { type: 'Point', coordinates: [city.longitude, city.latitude] },
    properties: { cityKey: city.key, name: city.name, regionId: city.regionId },
  }];
  return { type: 'FeatureCollection', features };
}
