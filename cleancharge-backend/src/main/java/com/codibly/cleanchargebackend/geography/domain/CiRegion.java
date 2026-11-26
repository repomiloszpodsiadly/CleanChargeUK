package com.codibly.cleanchargebackend.geography.domain;

import java.util.List;
import java.util.Optional;
import java.util.Arrays;

public enum CiRegion {
    NORTH_SCOTLAND(1, "North Scotland"),
    SOUTH_SCOTLAND(2, "South Scotland"),
    NORTH_WEST_ENGLAND(3, "North West England"),
    NORTH_EAST_ENGLAND(4, "North East England"),
    YORKSHIRE(5, "Yorkshire"),
    NORTH_WALES(6, "North Wales"),
    SOUTH_WALES(7, "South Wales"),
    WEST_MIDLANDS(8, "West Midlands"),
    EAST_MIDLANDS(9, "East Midlands"),
    EAST_ENGLAND(10, "East England"),
    SOUTH_WEST_ENGLAND(11, "South West England"),
    SOUTH_ENGLAND(12, "South England"),
    LONDON(13, "London"),
    SOUTH_EAST_ENGLAND(14, "South East England");

    private final int id;
    private final String shortName;

    CiRegion(int id, String shortName) {
        this.id = id;
        this.shortName = shortName;
    }

    public int getId() { return id; }
    public String getShortName() { return shortName; }

    public static List<CiRegion> dnoRegions() {
        return List.of(values());
    }

    public static CiRegion fromId(int id) {
        return findById(id).orElseThrow(() -> new IllegalArgumentException("Unknown region id: " + id));
    }

    public static Optional<CiRegion> findById(int id) {
        return Arrays.stream(values()).filter(region -> region.id == id).findFirst();
    }
}
