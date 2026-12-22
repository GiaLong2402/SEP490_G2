package com.hbsisms.feature.inventory.dto;

import java.math.BigDecimal;

/**
 * Bỏ lô nguyên liệu: {@code reason} = expired / damaged / other; {@code note} bắt buộc khi other.
 * {@code qty}: bắt buộc với lô còn hạn (bỏ một phần); lô hết hạn bỏ toàn bộ phần còn, bỏ qua {@code qty}.
 */
public record RawLotDiscardRequest(String reason, String note, BigDecimal qty) {}
