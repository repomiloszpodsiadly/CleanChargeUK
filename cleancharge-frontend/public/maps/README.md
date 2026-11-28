# DNO region geometry

`dno-regions.geojson` contains the 14 approximate Great Britain DNO licence areas used by the regional energy map. It is static application data and is not fetched from NESO at runtime.

## Source and transformation

- Source: [NESO, GB DNO Licence Areas 20240503 with GeoJson](https://www.neso.energy/data-portal/gis-boundaries-gb-dno-license-areas/gb_dno_licence_areas_20240503_with_geojson), published 2024-05-03.
- Direct download: <https://api.neso.energy/dataset/0e377f16-95e9-4c15-a1fc-49e06a39cfa0/resource/1c6a7dc0-1b6c-443a-bc67-5f7125649434/download/gb-dno-license-areas-20240503-as-geojson.geojson>
- Input CRS: EPSG:27700, OSGB 1936 / British National Grid.
- Output CRS: WGS84 longitude/latitude (EPSG:4326, RFC 7946).
- Transformation: `pyproj.Transformer.from_crs('EPSG:27700', 'EPSG:4326', always_xy=True)`; coordinates are rounded to six decimal places (about 0.1 m at this latitude). No geometry simplification or ring removal is applied. Each feature has a representative label point inside its largest polygon, rather than a potentially external centroid.
- Source SHA-256: `871d0b42c05fef95e2f3d4db2393be969489fbca45079bf83d96d160643ca5c2`.
- Measured topology check on the downloaded source: the transformed, rounded polygons differ from the source union by 150,017 mÂ² on a round trip to EPSG:27700; pairwise overlap is 633 mÂ² in the source and 635 mÂ² after conversion. No simplification was applied; the round-trip difference is within the expected sub-metre coordinate rounding and does not add a material gap or overlap.
- Mapping is explicit by the source `Area` label and checked against the source `ID`; it is never inferred from feature order or the source numeric ID alone. API names and IDs were checked against backend `CiRegion`.
- Source licence: [NESO Open Data Licence](https://www.neso.energy/data-portal/neso-open-licence). The boundaries are approximate, may be outdated, and are not legal service boundaries or proof of which DNO serves a particular address.

| API region ID | Application label | NESO source area | NESO source ID |
|---:|---|---|---:|
| 1 | North Scotland | North Scotland | 17 |
| 2 | South Scotland | South and Central Scotland | 18 |
| 3 | North West England | North West England | 16 |
| 4 | North East England | North East England | 15 |
| 5 | Yorkshire | Yorkshire | 23 |
| 6 | North Wales | North Wales, Merseyside and Cheshire | 13 |
| 7 | South Wales | South Wales | 21 |
| 8 | West Midlands | West Midlands | 14 |
| 9 | East Midlands | East Midlands | 11 |
| 10 | East England | East England | 10 |
| 11 | South West England | South West England | 22 |
| 12 | South England | Southern England | 20 |
| 13 | London | London | 12 |
| 14 | South East England | South East England | 19 |

## Regeneration and validation

With Python, `pyproj==3.8.0`, and `shapely==2.2.0` installed, download the source file above and run from the repository root:

```sh
python scripts/geo/prepare_dno_regions.py source.geojson cleancharge-frontend/public/maps/dno-regions.geojson
```

The script rejects a changed CRS, unexpected source area/ID, invalid geometry, out-of-range coordinates, duplicate or missing API region IDs, or any catalogue locality that is not strictly inside exactly its declared DNO polygon. It also checks that all 14 DNO regions have at least two locality choices. The result contains exactly 14 stable numeric feature IDs and `properties.regionId` values from 1 to 14. Northern Ireland and national aggregate IDs 15-17 are not features.

The map names NESO as the boundary data source; this is separate from the Carbon Intensity API attribution in the app footer. The basemap separately credits OpenFreeMap, OpenMapTiles and OpenStreetMap.

## Locality catalogue and point-in-polygon check

`dno-city-catalog.json` in the frontend source is the single catalogue used by the map search and the offline validators. Its 44 approximate city-centre/locality coordinates were seeded from the CCUK-004 R1 review package and are checked against this committed 2024 GeoJSON; they are not address lookups, service-boundary evidence, charger locations, or a claim that the search covers every settlement.

Run the dependency-free check from the repository root:

```sh
python scripts/geo/validate_dno_city_catalog.py
```

It validates every locality against exactly one matching Polygon or MultiPolygon, respects polygon holes, confirms at least two localities for each API DNO ID 1-14, checks the existing 14 label points, and confirms Belfast matches no GB feature. It also asserts Liverpool=6, York=4, Coventry=9 and Oxford=12. When regenerating the geometry from the source dataset, `prepare_dno_regions.py` reads the same catalogue and performs Shapely containment checks before writing output.

The region 6 API/catalogue name remains `North Wales`; the map displays its licence-area coverage name, `North Wales, Merseyside and Cheshire`, where there is room. This reflects the NESO DNO coverage and is not a political-boundary claim.
