package com.hbsisms.feature.catalog;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class SellPriceReviewServiceTest {

    @Test
    void needsReviewOnlyWhenListPriceIsBelowCost() {
        assertTrue(SellPriceReviewService.needsReview(new BigDecimal("100000"), new BigDecimal("120000")));
        assertFalse(SellPriceReviewService.needsReview(new BigDecimal("160000"), new BigDecimal("100000")));
        assertFalse(SellPriceReviewService.needsReview(null, null));
    }

    @Test
    void doesNotNagWhenStillProfitableEvenIfBelowTargetMarkup() {
        // Giá 275.000, vốn BQ 204.742: còn lãi dù thấp hơn mức lãi mong muốn → không nhắc.
        assertFalse(SellPriceReviewService.needsReview(new BigDecimal("275000"), new BigDecimal("204742")));
        // Bán dưới vốn BQ → nhắc.
        assertTrue(SellPriceReviewService.needsReview(new BigDecimal("275000"), new BigDecimal("280000")));
    }
}
