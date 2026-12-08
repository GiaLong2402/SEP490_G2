package com.hbsisms.feature.storefront.dto;

import com.hbsisms.feature.sales.dto.OrderDetailResponse;
import org.springframework.lang.Nullable;

/** 201 body of POST /checkout. */
public record CheckoutResponse(OrderDetailResponse order, @Nullable CheckoutPaymentResponse payment) {
}
