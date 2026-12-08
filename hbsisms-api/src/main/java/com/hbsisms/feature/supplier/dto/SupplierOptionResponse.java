package com.hbsisms.feature.supplier.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.hbsisms.feature.supplier.GoodsGroup;
import com.hbsisms.feature.supplier.Supplier;
import com.hbsisms.feature.supplier.SupplierType;
import java.util.List;

/** Một dòng trong ô chọn nhà cung cấp. */
public record SupplierOptionResponse(
        Long id,
        String code,
        String name,
        SupplierType supplierType,
        /** Jackson boolean isXxx dễ ra {@code active}; khóa tên JSON khớp FE. */
        @JsonProperty("isActive") boolean isActive,
        /** Nhóm hàng nhà cung cấp bán; phiếu nhập dùng để đưa nhà cung cấp đúng nhóm lên trước. */
        List<GoodsGroup> goodsGroups) {

    public static SupplierOptionResponse from(Supplier s) {
        return new SupplierOptionResponse(
                s.getId(), s.getCode(), s.getName(), s.getSupplierType(), s.isActive(), SupplierResponse.groupsOf(s));
    }
}
