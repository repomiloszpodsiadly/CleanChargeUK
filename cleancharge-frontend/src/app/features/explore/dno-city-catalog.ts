import cityCatalog from './dno-city-catalog.json';

export interface DnoCity {
  key: string;
  name: string;
  longitude: number;
  latitude: number;
  regionId: number;
  aliases?: string[];
}

export const DNO_CITIES: readonly DnoCity[] = cityCatalog as DnoCity[];
export const DNO_CITY_BY_KEY = new Map(DNO_CITIES.map((city) => [city.key, city]));
