import { ExpressionSpecification } from 'maplibre-gl';

export type EnergyMapMetric = 'clean' | 'intensity';

export interface PaletteStop {
  value: number;
  color: string;
}

export const NO_DATA_COLOR = '#64748B';

export const MAP_PALETTES: Record<EnergyMapMetric, readonly PaletteStop[]> = {
  clean: [
    { value: 0, color: '#B91C1C' },
    { value: 20, color: '#F97316' },
    { value: 40, color: '#FACC15' },
    { value: 60, color: '#84CC16' },
    { value: 80, color: '#10B981' },
    { value: 100, color: '#2DD4BF' },
  ],
  intensity: [
    { value: 0, color: '#059669' },
    { value: 50, color: '#2DD4BF' },
    { value: 100, color: '#A3E635' },
    { value: 200, color: '#FACC15' },
    { value: 300, color: '#F97316' },
    { value: 450, color: '#B91C1C' },
  ],
};

export function colorForMetricValue(metric: EnergyMapMetric, value: number | null): string {
  if (value === null || !Number.isFinite(value) || value < 0 || (metric === 'clean' && value > 100)) {
    return NO_DATA_COLOR;
  }
  const stops = MAP_PALETTES[metric];
  const bounded = Math.min(value, stops.at(-1)!.value);
  const upperIndex = stops.findIndex((stop) => stop.value >= bounded);
  if (upperIndex <= 0) return stops[0].color;
  if (upperIndex < 0) return stops.at(-1)!.color;
  const lower = stops[upperIndex - 1];
  const upper = stops[upperIndex];
  const ratio = (bounded - lower.value) / (upper.value - lower.value);
  return `#${[1, 3, 5].map((offset) => {
    const start = Number.parseInt(lower.color.slice(offset, offset + 2), 16);
    const end = Number.parseInt(upper.color.slice(offset, offset + 2), 16);
    return Math.round(start + (end - start) * ratio).toString(16).padStart(2, '0');
  }).join('')}`.toUpperCase();
}

export function mapColorExpression(metric: EnergyMapMetric): ExpressionSpecification {
  const palette = MAP_PALETTES[metric];
  const interpolation: unknown[] = ['interpolate', ['linear'], ['feature-state', 'value']];
  for (const stop of palette) interpolation.push(stop.value, stop.color);
  return [
    'case',
    ['boolean', ['feature-state', 'available'], false],
    interpolation,
    NO_DATA_COLOR,
  ] as unknown as ExpressionSpecification;
}

function opacityAt(selected: number, hovered: number, normal: number, missing: number): unknown[] {
  return [
    'case',
    ['boolean', ['feature-state', 'available'], false],
    [
      'case',
      ['boolean', ['feature-state', 'selected'], false], selected,
      ['boolean', ['feature-state', 'hovered'], false], hovered,
      normal,
    ],
    missing,
  ];
}

export function mapFillOpacityExpression(): ExpressionSpecification {
  return [
    'interpolate', ['linear'], ['zoom'],
    3.5, opacityAt(0.68, 0.64, 0.54, 0.28),
    7, opacityAt(0.58, 0.54, 0.42, 0.22),
    12, opacityAt(0.44, 0.4, 0.24, 0.12),
  ] as unknown as ExpressionSpecification;
}
