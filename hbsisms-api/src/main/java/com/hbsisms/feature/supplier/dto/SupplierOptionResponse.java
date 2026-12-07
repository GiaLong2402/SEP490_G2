package com.hbsisms.feature.supplier.dto;

import com.hbsisms.feature.supplier.Supplier;
import com.hbsisms.feature.supplier.SupplierType;

/** Một dòng trong ô chọn nhà cung cấp. */
public record SupplierOptionResponse(Long id, String code, String name, SupplierType supplierType, boolean isActive) {

    public static SupplierOptionResponse from(Supplier s) {
        return new SupplierOptionResponse(s.getId(), s.getCode(), s.getName(), s.getSupplierType(), s.isActive());
    }
}
