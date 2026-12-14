package com.hbsisms.feature.catalog;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class SellPriceReviewServiceTest {

    @Test
    void needsReviewWhenListBelowCostOrSuggested() {
        assertTrue(SellPriceReviewService.needsReview(
                new BigDecimal("100000"), new BigDecimal("120000"), new BigDecimal("156000")));
        assertTrue(SellPriceReviewService.needsReview(
                new BigDecimal("140000"), new BigDecimal("100000"), new BigDecimal("150000")));
        assertFalse(SellPriceReviewService.needsReview(
                new BigDecimal("160000"), new BigDecimal("100000"), new BigDecimal("150000")));
        assertFalse(SellPriceReviewService.needsReview(null, null, null));
    }
}
