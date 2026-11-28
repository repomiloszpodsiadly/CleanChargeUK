#!/usr/bin/env python3
"""Convert the official NESO DNO polygons to validated RFC 7946 GeoJSON."""

from __future__ import annotations

import argparse
import json
from collections import Counter
from pathlib import Path

from pyproj import Transformer
from shapely import transform as transform_geometry
from shapely.geometry import Point, mapping, shape
from shapely import union_all


SOURCE_CRS = "EPSG:27700"
TARGET_CRS = "EPSG:4326"
REGIONS = {
    "North Scotland": (1, "North Scotland", 17),
    "South and Central Scotland": (2, "South Scotland", 18),
    "North West England": (3, "North West England", 16),
    "North East England": (4, "North East England", 15),
    "Yorkshire": (5, "Yorkshire", 23),
    "North Wales, Merseyside and Cheshire": (6, "North Wales", 13),
    "South Wales": (7, "South Wales", 21),
    "West Midlands": (8, "West Midlands", 14),
    "East Midlands": (9, "East Midlands", 11),
    "East England": (10, "East England", 10),
    "South West England": (11, "South West England", 22),
    "Southern England": (12, "South England", 20),
    "London": (13, "London", 12),
    "South East England": (14, "South East England", 19),
}
CITY_CATALOG = Path(__file__).resolve().parents[2] / (
    "cleancharge-frontend/src/app/features/explore/dno-city-catalog.json"
)
COORDINATE_PRECISION = 6
MAX_ROUND_TRIP_UNION_DIFFERENCE_M2 = 250_000


def round_coordinates(value):
    if isinstance(value, (list, tuple)):
        return [round_coordinates(item) for item in value]
    if isinstance(value, float):
        return round(value, COORDINATE_PRECISION)
    return value


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="downloaded NESO 2024-05-03 GeoJSON")
    parser.add_argument("output", type=Path, help="destination RFC 7946 GeoJSON")
    args = parser.parse_args()

    document = json.loads(args.source.read_text(encoding="utf-8"))
    source_crs = document.get("crs", {}).get("properties", {}).get("name", "")
    if "27700" not in source_crs:
        raise ValueError(f"Expected NESO EPSG:27700 coordinates; found {source_crs!r}")
    if document.get("type") != "FeatureCollection":
        raise ValueError("NESO input must be a GeoJSON FeatureCollection")

    transformer = Transformer.from_crs(SOURCE_CRS, TARGET_CRS, always_xy=True)
    seen: set[int] = set()
    output_features = []
    geometries_by_id = {}
    source_geometries_by_id = {}

    for feature in document.get("features", []):
        properties = feature.get("properties") or {}
        area = properties.get("Area")
        if area not in REGIONS:
            raise ValueError(f"Unexpected NESO area name: {area!r}")
        region_id, region_name, expected_source_id = REGIONS[area]
        if properties.get("ID") != expected_source_id:
            raise ValueError(
                f"NESO source ID for {area!r} changed: {properties.get('ID')!r}; "
                f"expected {expected_source_id}"
            )
        if region_id in seen:
            raise ValueError(f"Duplicate API region ID: {region_id}")

        source_geometry = shape(feature["geometry"])
        if source_geometry.geom_type not in {"Polygon", "MultiPolygon"} or not source_geometry.is_valid:
            raise ValueError(f"Invalid source geometry for {area!r}: {source_geometry.geom_type}")
        geometry = transform_geometry(source_geometry, transformer.transform, interleaved=False)
        coordinates = round_coordinates(mapping(geometry)["coordinates"])
        geometry_json = {"type": geometry.geom_type, "coordinates": coordinates}
        rounded_geometry = shape(geometry_json)
        if not rounded_geometry.is_valid:
            raise ValueError(f"Rounded WGS84 geometry is invalid for {area!r}")
        west, south, east, north = rounded_geometry.bounds
        if not (-9 <= west <= east <= 3 and 49 <= south <= north <= 61):
            raise ValueError(f"WGS84 bounds are outside Great Britain for {area!r}: {rounded_geometry.bounds}")

        seen.add(region_id)
        geometries_by_id[region_id] = rounded_geometry
        source_geometries_by_id[region_id] = source_geometry
        parts = list(source_geometry.geoms) if source_geometry.geom_type == "MultiPolygon" else [source_geometry]
        label_point_source = max(parts, key=lambda polygon: polygon.area).representative_point()
        label_point = transform_geometry(label_point_source, transformer.transform, interleaved=False)
        label_coordinates = [round(label_point.x, COORDINATE_PRECISION), round(label_point.y, COORDINATE_PRECISION)]
        if not rounded_geometry.contains(Point(*label_coordinates)):
            raise ValueError(f"Interior label point is outside rounded geometry for {area!r}")
        output_features.append({
            "type": "Feature",
            "id": region_id,
            "properties": {
                "regionId": region_id,
                "name": region_name,
                "sourceArea": area,
                "labelPoint": label_coordinates,
            },
            "geometry": geometry_json,
        })

    if seen != set(range(1, 15)):
        raise ValueError(f"Expected API region IDs 1-14 exactly; found {sorted(seen)}")

    locality_catalog = json.loads(CITY_CATALOG.read_text(encoding="utf-8"))
    locality_counts: Counter[int] = Counter()
    locality_keys: set[str] = set()
    for locality in locality_catalog:
        key = locality.get("key")
        city = locality.get("name")
        longitude = locality.get("longitude")
        latitude = locality.get("latitude")
        expected_region_id = locality.get("regionId")
        if not isinstance(key, str) or not key.strip() or key in locality_keys:
            raise ValueError(f"Locality key is missing or duplicated: {key!r}")
        if expected_region_id not in geometries_by_id:
            raise ValueError(f"{city} declares unsupported API region ID {expected_region_id!r}")
        if not isinstance(longitude, (int, float)) or not isinstance(latitude, (int, float)):
            raise ValueError(f"{city} must have numeric longitude and latitude")
        matches = [region_id for region_id, geometry in geometries_by_id.items()
                   if geometry.contains(Point(longitude, latitude))]
        if matches != [expected_region_id]:
            raise ValueError(f"{city} expected region {expected_region_id}, found {matches}")
        locality_keys.add(key)
        locality_counts[expected_region_id] += 1

    if len(locality_catalog) < 40 or len(locality_catalog) > 45:
        raise ValueError(f"Expected 40-45 verified localities, found {len(locality_catalog)}")
    if any(locality_counts[region_id] < 2 for region_id in range(1, 15)):
        raise ValueError(f"Every DNO region needs at least two localities: {dict(locality_counts)}")
    if any(city.get("name", "").casefold() == "belfast" for city in locality_catalog):
        raise ValueError("Belfast must not be included in the Great Britain locality catalogue")

    inverse_transformer = Transformer.from_crs(TARGET_CRS, SOURCE_CRS, always_xy=True)
    round_trip_geometries = {
        region_id: transform_geometry(geometry, inverse_transformer.transform, interleaved=False)
        for region_id, geometry in geometries_by_id.items()
    }
    source_union = union_all(list(source_geometries_by_id.values()))
    round_trip_union = union_all(list(round_trip_geometries.values()))
    union_difference_m2 = source_union.symmetric_difference(round_trip_union).area
    if union_difference_m2 > MAX_ROUND_TRIP_UNION_DIFFERENCE_M2:
        raise ValueError(f"Reprojection/rounding changed the union by {union_difference_m2:.1f} m²")

    source_overlap_m2 = 0.0
    round_trip_overlap_m2 = 0.0
    region_ids = sorted(source_geometries_by_id)
    for index, first_id in enumerate(region_ids):
        for second_id in region_ids[index + 1:]:
            source_overlap_m2 += source_geometries_by_id[first_id].intersection(
                source_geometries_by_id[second_id]
            ).area
            round_trip_overlap_m2 += round_trip_geometries[first_id].intersection(
                round_trip_geometries[second_id]
            ).area
    if abs(round_trip_overlap_m2 - source_overlap_m2) > 5:
        raise ValueError(
            "Reprojection/rounding materially changed inter-region overlap "
            f"({source_overlap_m2:.1f} → {round_trip_overlap_m2:.1f} m²)"
        )

    output = {"type": "FeatureCollection", "features": sorted(output_features, key=lambda item: item["id"])}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(output, separators=(",", ":"), ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Wrote {len(output_features)} valid DNO polygons to {args.output} ({args.output.stat().st_size} bytes)")
    print(f"Verified {len(locality_catalog)} locality points; per-region counts: " + ", ".join(
        f"{region_id}: {locality_counts[region_id]}" for region_id in range(1, 15)
    ))
    print(
        f"Round-trip union difference: {union_difference_m2:.1f} m²; "
        f"source/output pairwise overlap: {source_overlap_m2:.1f}/{round_trip_overlap_m2:.1f} m²"
    )


if __name__ == "__main__":
    main()
