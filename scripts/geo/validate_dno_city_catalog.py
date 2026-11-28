#!/usr/bin/env python3
"""Validate the shared city catalogue against the committed DNO GeoJSON."""

from __future__ import annotations

import json
from collections import Counter
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
GEOMETRY_PATH = ROOT / "cleancharge-frontend/public/maps/dno-regions.geojson"
CATALOG_PATH = ROOT / "cleancharge-frontend/src/app/features/explore/dno-city-catalog.json"
EXPECTED_IDS = set(range(1, 15))
KNOWN_IDS = {"Liverpool": 6, "York": 4, "Coventry": 9, "Oxford": 12}
BELFAST = (-5.9301, 54.5973)


def ring_location(point: tuple[float, float], ring: list[list[float]]) -> int:
    """Return 1 for inside, 0 for boundary, and -1 for outside a ring."""
    x, y = point
    inside = False
    for index, first in enumerate(ring):
        second = ring[(index + 1) % len(ring)]
        x1, y1 = first
        x2, y2 = second
        cross = (x - x1) * (y2 - y1) - (y - y1) * (x2 - x1)
        if abs(cross) <= 1e-10 and min(x1, x2) - 1e-10 <= x <= max(x1, x2) + 1e-10 \
                and min(y1, y2) - 1e-10 <= y <= max(y1, y2) + 1e-10:
            return 0
        if (y1 > y) != (y2 > y):
            crossing_x = (x2 - x1) * (y - y1) / (y2 - y1) + x1
            if x < crossing_x:
                inside = not inside
    return 1 if inside else -1


def polygon_contains(point: tuple[float, float], rings: list[list[list[float]]]) -> bool:
    outer = ring_location(point, rings[0])
    if outer != 1:
        return False
    return all(ring_location(point, hole) == -1 for hole in rings[1:])


def geometry_contains(point: tuple[float, float], geometry: dict) -> bool:
    if geometry["type"] == "Polygon":
        return polygon_contains(point, geometry["coordinates"])
    if geometry["type"] == "MultiPolygon":
        return any(polygon_contains(point, polygon) for polygon in geometry["coordinates"])
    raise ValueError(f"Unsupported DNO geometry: {geometry.get('type')!r}")


def matching_regions(point: tuple[float, float], features: list[dict]) -> list[int]:
    return [feature["properties"]["regionId"] for feature in features
            if geometry_contains(point, feature["geometry"])]


def main() -> None:
    geometry = json.loads(GEOMETRY_PATH.read_text(encoding="utf-8"))
    catalog = json.loads(CATALOG_PATH.read_text(encoding="utf-8"))
    features = geometry.get("features", [])
    ids = [feature.get("properties", {}).get("regionId") for feature in features]
    if geometry.get("type") != "FeatureCollection" or set(ids) != EXPECTED_IDS or len(ids) != 14:
        raise ValueError(f"Expected the existing 14 DNO features; found IDs {ids!r}")

    feature_by_id = {feature["properties"]["regionId"]: feature for feature in features}
    for feature in features:
        point = tuple(feature["properties"]["labelPoint"])
        matches = matching_regions(point, features)
        region_id = feature["properties"]["regionId"]
        if matches != [region_id]:
            raise ValueError(f"DNO {region_id} label point must match only its own feature; found {matches}")

    keys: set[str] = set()
    names: set[str] = set()
    counts: Counter[int] = Counter()
    for city in catalog:
        key, name = city.get("key"), city.get("name")
        lon, lat, region_id = city.get("longitude"), city.get("latitude"), city.get("regionId")
        if not isinstance(key, str) or not key.strip() or key in keys:
            raise ValueError(f"City key is missing or duplicated: {key!r}")
        if not isinstance(name, str) or not name.strip() or name.casefold() in names:
            raise ValueError(f"City name is missing or duplicated: {name!r}")
        if not isinstance(lon, (int, float)) or not isinstance(lat, (int, float)) \
                or not (-180 <= lon <= 180 and -90 <= lat <= 90):
            raise ValueError(f"Invalid lon/lat for {name}: {(lon, lat)!r}")
        if region_id not in EXPECTED_IDS:
            raise ValueError(f"Unsupported DNO region ID for {name}: {region_id!r}")
        aliases = city.get("aliases", [])
        if not isinstance(aliases, list) or any(not isinstance(alias, str) or not alias.strip() for alias in aliases):
            raise ValueError(f"Invalid aliases for {name}")
        point = (float(lon), float(lat))
        matches = matching_regions(point, features)
        if matches != [region_id]:
            raise ValueError(f"{name} declared DNO {region_id}, geometry matches {matches}")
        keys.add(key)
        names.add(name.casefold())
        counts[region_id] += 1

    for name, expected_region_id in KNOWN_IDS.items():
        city = next((item for item in catalog if item["name"] == name), None)
        if city is None or city["regionId"] != expected_region_id:
            raise ValueError(f"{name} must be catalogued in DNO {expected_region_id}")
    if any(counts[region_id] < 2 for region_id in EXPECTED_IDS):
        raise ValueError(f"Each DNO region needs at least two localities: {dict(sorted(counts.items()))}")
    if any(item["name"].casefold() == "belfast" for item in catalog):
        raise ValueError("Belfast must remain outside the GB locality catalogue")
    if matching_regions(BELFAST, features):
        raise ValueError("Belfast must match no Great Britain DNO feature")

    print(f"Validated {len(catalog)} city/locality points against {len(features)} unchanged DNO features.")
    print("Per-region locality counts: " + ", ".join(f"{region_id}: {counts[region_id]}" for region_id in sorted(counts)))
    print("Verified Liverpool=6, York=4, Coventry=9, Oxford=12; Belfast matches no DNO feature.")


if __name__ == "__main__":
    main()
