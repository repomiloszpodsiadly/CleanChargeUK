package com.codibly.cleanchargebackend.geography.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CiRegionTest {

    @Test
    void catalogContainsOnlyTheFourteenSupportedRegionsInPublicOrder() {
        assertThat(CiRegion.dnoRegions()).containsExactly(CiRegion.values());
        assertThat(CiRegion.dnoRegions()).extracting(CiRegion::getId)
                .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14);
    }

    @Test
    void rejectsAggregateAndUnsupportedRegionIds() {
        for (int id : new int[] { 0, 15, 16, 17, 18 }) {
            assertThat(CiRegion.findById(id)).isEmpty();
            assertThatThrownBy(() -> CiRegion.fromId(id)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
