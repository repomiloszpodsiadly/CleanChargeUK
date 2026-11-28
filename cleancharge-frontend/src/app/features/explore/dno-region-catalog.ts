export interface DnoRegion {
  id: number;
  name: string;
  shortName: string;
  coverageName?: string;
}

export const DNO_REGIONS: readonly DnoRegion[] = [
  { id: 1, name: 'North Scotland', shortName: 'N Scotland' },
  { id: 2, name: 'South Scotland', shortName: 'S Scotland' },
  { id: 3, name: 'North West England', shortName: 'N West' },
  { id: 4, name: 'North East England', shortName: 'N East' },
  { id: 5, name: 'Yorkshire', shortName: 'Yorkshire' },
  { id: 6, name: 'North Wales', shortName: 'N Wales', coverageName: 'North Wales, Merseyside and Cheshire' },
  { id: 7, name: 'South Wales', shortName: 'S Wales' },
  { id: 8, name: 'West Midlands', shortName: 'W Midlands' },
  { id: 9, name: 'East Midlands', shortName: 'E Midlands' },
  { id: 10, name: 'East England', shortName: 'E England' },
  { id: 11, name: 'South West England', shortName: 'S West' },
  { id: 12, name: 'South England', shortName: 'S England' },
  { id: 13, name: 'London', shortName: 'London' },
  { id: 14, name: 'South East England', shortName: 'S East' },
];

export const DNO_REGION_BY_ID = new Map(DNO_REGIONS.map((region) => [region.id, region]));

export function displayNameForRegion(regionId: number): string {
  const region = DNO_REGION_BY_ID.get(regionId);
  return region?.coverageName ?? region?.name ?? 'Selected region';
}
