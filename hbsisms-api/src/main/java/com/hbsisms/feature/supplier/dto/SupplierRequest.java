package com.hbsisms.feature.supplier.dto;

import com.hbsisms.feature.supplier.SupplierType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SupplierRequest(
        @NotBlank(message = "Vui lòng nhập tên nhà cung cấp")
        @Size(max = 160, message = "Tên nhà cung cấp tối đa 160 ký tự")
        String name,

        /** Bỏ trống → Khác. */
        SupplierType supplierType,

        @Size(max = 120, message = "Người liên hệ tối đa 120 ký tự")
        String contactName,

        @Size(max = 20, message = "Số điện thoại tối đa 20 ký tự")
        String phone,

        @Size(max = 120, message = "Email tối đa 120 ký tự")
        String email,

        @Size(max = 20, message = "Mã số thuế tối đa 20 ký tự")
        String taxCode,

        @Size(max = 300, message = "Địa chỉ tối đa 300 ký tự")
        String address,

        @Size(max = 2000, message = "Ghi chú tối đa 2000 ký tự")
        String note,

        /** Bỏ trống → đang hợp tác. */
        Boolean isActive) {
}
