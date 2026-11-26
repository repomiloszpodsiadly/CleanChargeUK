const FUEL_COLORS: Readonly<Record<string, string>> = {
  wind: 'var(--cc-fuel-wind)',
  solar: 'var(--cc-fuel-solar)',
  nuclear: 'var(--cc-fuel-nuclear)',
  hydro: 'var(--cc-fuel-hydro)',
  biomass: 'var(--cc-fuel-biomass)',
  gas: 'var(--cc-fuel-gas)',
  coal: 'var(--cc-fuel-coal)',
  imports: 'var(--cc-fuel-imports)',
  other: 'var(--cc-fuel-other)',
};

export function fuelColor(fuel: string): string {
  return FUEL_COLORS[fuel.trim().toLowerCase()] ?? FUEL_COLORS['other'];
}

export function fuelLabel(fuel: string): string {
  return fuel.length === 0 ? 'Unknown' : `${fuel[0].toUpperCase()}${fuel.slice(1).toLowerCase()}`;
}
