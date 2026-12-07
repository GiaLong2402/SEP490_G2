package com.hbsisms.feature.supplier.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.hbsisms.feature.supplier.Supplier;
import com.hbsisms.feature.supplier.SupplierType;
import java.time.Instant;

/** Nhà cung cấp + số phiếu nhập (chưa hủy) và lần nhập gần nhất. */
public record SupplierResponse(
        Long id,
        String code,
        String name,
        SupplierType supplierType,
        String contactName,
        String phone,
        String email,
        String taxCode,
        String address,
        String note,
        @JsonProperty("isActive") boolean isActive,
        long receiptCount,
        Instant lastReceiptAt,
        Instant createdAt,
        Instant updatedAt) {

    public static SupplierResponse from(Supplier s, long receiptCount, Instant lastReceiptAt) {
        return new SupplierResponse(
                s.getId(),
                s.getCode(),
                s.getName(),
                s.getSupplierType(),
                s.getContactName(),
                s.getPhone(),
                s.getEmail(),
                s.getTaxCode(),
                s.getAddress(),
                s.getNote(),
                s.isActive(),
                receiptCount,
                lastReceiptAt,
                s.getCreatedAt(),
                s.getUpdatedAt());
    }
}
