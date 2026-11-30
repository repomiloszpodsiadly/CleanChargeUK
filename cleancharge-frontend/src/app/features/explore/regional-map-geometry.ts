import type { Feature, FeatureCollection } from 'geojson';

import { DNO_REGIONS } from './dno-region-catalog';

export interface RegionGeometryFeature extends Feature {
  id: number;
  properties: {
    regionId: number;
    name: string;
    shortName?: string;
    labelPoint: [number, number];
  };
}

export interface RegionGeometryCollection extends FeatureCollection {
  features: RegionGeometryFeature[];
}

export function validateRegionalGeometry(payload: unknown): RegionGeometryCollection {
  if (typeof payload !== 'object' || payload === null || !('type' in payload)
      || payload.type !== 'FeatureCollection' || !('features' in payload) || !Array.isArray(payload.features)) {
    throw new Error('Invalid boundary collection');
  }
  const features = payload.features as unknown[];
  if (features.length !== DNO_REGIONS.length) throw new Error('Unexpected DNO region count');
  const ids = new Set<number>();
  const valid = features.map((raw): RegionGeometryFeature => {
    if (typeof raw !== 'object' || raw === null || !('id' in raw) || !('properties' in raw)
        || !('geometry' in raw) || typeof raw.properties !== 'object' || raw.properties === null) {
      throw new Error('Invalid boundary feature');
    }
    const feature = raw as Feature;
    const properties = feature.properties as Record<string, unknown>;
    const id = properties['regionId'];
    const labelPoint = properties['labelPoint'];
    if (!Number.isInteger(id) || !DNO_REGIONS.some((region) => region.id === id) || ids.has(id as number)
        || !Array.isArray(labelPoint) || labelPoint.length !== 2
        || labelPoint.some((coordinate) => typeof coordinate !== 'number' || !Number.isFinite(coordinate))
        || typeof properties['name'] !== 'string'
        || !feature.geometry || (feature.geometry.type !== 'Polygon' && feature.geometry.type !== 'MultiPolygon')) {
      throw new Error('Invalid DNO boundary properties');
    }
    ids.add(id as number);
    return { ...feature, id: id as number, properties: {
      regionId: id as number,
      name: properties['name'],
      shortName: typeof properties['shortName'] === 'string' ? properties['shortName'] : undefined,
      labelPoint: labelPoint as [number, number],
    } } as RegionGeometryFeature;
  });
  if (ids.size !== DNO_REGIONS.length) throw new Error('Incomplete DNO boundary set');
  return { type: 'FeatureCollection', features: valid } as RegionGeometryCollection;
}

function collectCoordinates(value: unknown, points: number[][]): void {
  if (!Array.isArray(value)) return;
  if (value.length >= 2 && typeof value[0] === 'number' && typeof value[1] === 'number') {
    points.push([value[0], value[1]]);
    return;
  }
  for (const nested of value) collectCoordinates(nested, points);
}

export function regionalGeometryBounds(
  features: readonly RegionGeometryFeature[],
): [[number, number], [number, number]] | null {
  const points: number[][] = [];
  for (const feature of features) {
    if (feature.geometry && 'coordinates' in feature.geometry) {
      collectCoordinates(feature.geometry.coordinates, points);
    }
  }
  if (points.length === 0) return null;
  const longitudes = points.map(([longitude]) => longitude);
  const latitudes = points.map(([, latitude]) => latitude);
  return [
    [Math.min(...longitudes), Math.min(...latitudes)],
    [Math.max(...longitudes), Math.max(...latitudes)],
  ];
}
