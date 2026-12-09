package com.hbsisms.feature.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Shared percent helpers for analytics responses. */
public final class AnalyticsRates {

    private AnalyticsRates() {}

    /** {@code part / total * 100}, scale 2; 0 when total is 0. */
    public static BigDecimal ratePct(long part, long total) {
        if (total <= 0L) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(part)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    /** Round nullable average hours to 2 dp; null stays null. */
    public static BigDecimal hoursOrNull(Double hours) {
        if (hours == null || hours.isNaN() || hours.isInfinite()) {
            return null;
        }
        return BigDecimal.valueOf(hours).setScale(2, RoundingMode.HALF_UP);
    }
}
