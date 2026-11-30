import { RegionGeometryFeature, regionalGeometryBounds } from './regional-map-geometry';

describe('regionalGeometryBounds', () => {
  it('returns the outer bounds of nested polygon coordinates', () => {
    const feature: RegionGeometryFeature = {
      type: 'Feature',
      id: 1,
      properties: { regionId: 1, name: 'North Scotland', labelPoint: [-4, 57] },
      geometry: {
        type: 'Polygon',
        coordinates: [[[-5, 56], [-3, 56], [-3, 58], [-5, 56]]],
      },
    };

    expect(regionalGeometryBounds([feature])).toEqual([[-5, 56], [-3, 58]]);
  });

  it('returns null when the feature collection has no coordinates', () => {
    expect(regionalGeometryBounds([])).toBeNull();
  });
});
