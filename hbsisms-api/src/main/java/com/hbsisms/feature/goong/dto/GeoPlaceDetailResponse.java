package com.hbsisms.feature.goong.dto;

import java.math.BigDecimal;

/** Chi tiết địa điểm sau khi chọn gợi ý (tọa độ + địa chỉ). */
public record GeoPlaceDetailResponse(
        String placeId,
        String name,
        String formattedAddress,
        BigDecimal latitude,
        BigDecimal longitude) {}
