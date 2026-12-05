package com.hbsisms.feature.goong;

import java.math.BigDecimal;

/** Khoảng cách shop → điểm giao. {@code estimated=true} khi dùng chim bay / fallback. */
public record DistanceResult(BigDecimal distanceKm, boolean estimated) {}
