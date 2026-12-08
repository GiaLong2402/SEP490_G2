package com.hbsisms.feature.supplier.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.hbsisms.feature.supplier.GoodsGroup;
import com.hbsisms.feature.supplier.Supplier;
import com.hbsisms.feature.supplier.SupplierType;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;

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
        Instant updatedAt,
        /** Nhóm hàng nhà cung cấp bán, theo thứ tự Kho lạnh → Khay → Túi → Gia vị. */
        List<GoodsGroup> goodsGroups,
        /** Chưa có phiếu nhập nào (kể cả đã hủy) → được xóa hẳn. */
        boolean deletable) {

    public static SupplierResponse from(Supplier s, long receiptCount, Instant lastReceiptAt) {
        return from(s, receiptCount, lastReceiptAt, receiptCount);
    }

    public static SupplierResponse from(Supplier s, long receiptCount, Instant lastReceiptAt, long totalReceipts) {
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
                s.getUpdatedAt(),
                groupsOf(s),
                totalReceipts == 0);
    }

    /** Nhóm hàng theo thứ tự cố định (rỗng khi chưa phân nhóm). */
    public static List<GoodsGroup> groupsOf(Supplier s) {
        return s.getGoodsGroups() == null || s.getGoodsGroups().isEmpty()
                ? List.of()
                : List.copyOf(EnumSet.copyOf(s.getGoodsGroups()));
    }
}
