import { colorForMetricValue, mapColorExpression, mapFillOpacityExpression, NO_DATA_COLOR } from './map-palette';
import { validateStyleMin } from '@maplibre/maplibre-gl-style-spec';
import type { StyleSpecification } from 'maplibre-gl';

describe('regional map expressions', () => {
  it('places zoom only at the outer camera interpolation input', () => {
    const expression = mapFillOpacityExpression() as unknown[];
    const zoomPaths: number[][] = [];
    const visit = (value: unknown, path: number[] = []): void => {
      if (!Array.isArray(value)) return;
      if (value[0] === 'zoom') zoomPaths.push(path);
      value.forEach((nested, index) => visit(nested, [...path, index]));
    };
    visit(expression);
    expect(expression[0]).toBe('interpolate');
    expect(expression[2]).toEqual(['zoom']);
    expect(zoomPaths).toEqual([[2]]);
  });

  it('uses the shared palette and keeps zero distinct from missing data', () => {
    expect(colorForMetricValue('clean', 0)).not.toBe(NO_DATA_COLOR);
    expect(colorForMetricValue('clean', null)).toBe(NO_DATA_COLOR);
    expect(mapColorExpression('clean')).toEqual([
      'case', ['boolean', ['feature-state', 'available'], false],
      ['interpolate', ['linear'], ['feature-state', 'value'],
        0, '#B91C1C', 20, '#F97316', 40, '#FACC15', 60, '#84CC16', 80, '#10B981', 100, '#2DD4BF'],
      NO_DATA_COLOR,
    ]);
  });

  it('passes the installed MapLibre style validator with the real layer expressions', () => {
    const style = {
      version: 8,
      sources: {
        regions: {
          type: 'geojson',
          data: { type: 'FeatureCollection', features: [] },
          promoteId: 'regionId',
        },
        labels: {
          type: 'geojson',
          data: { type: 'FeatureCollection', features: [] },
          promoteId: 'regionId',
        },
      },
      layers: [
        {
          id: 'cleancharge-dno-fill',
          type: 'fill',
          source: 'regions',
          paint: {
            'fill-color': mapColorExpression('clean'),
            'fill-opacity': mapFillOpacityExpression(),
          },
        },
        {
          id: 'cleancharge-dno-labels',
          type: 'symbol',
          source: 'labels',
          layout: {
            'text-field': ['step', ['zoom'], ['get', 'labelText'], 8, ['get', 'fullLabelText']],
            'text-font': ['Noto Sans Regular'],
            'text-size': ['interpolate', ['linear'], ['zoom'], 4, 9, 6, 11, 9, 12],
          },
        },
      ],
    } as unknown as StyleSpecification;

    expect(validateStyleMin(style)).toEqual([]);
  });
});
