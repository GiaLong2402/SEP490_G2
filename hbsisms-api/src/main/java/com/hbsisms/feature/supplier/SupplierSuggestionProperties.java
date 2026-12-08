package com.hbsisms.feature.supplier;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Gợi ý nhà cung cấp khi lập phiếu nhập. Bound from {@code app.supplier-suggestion.*}.
 *
 * @param minReceipts số phiếu tối thiểu với món đó mới xếp hạng; ít hơn = "Chưa đủ dữ liệu"
 */
@ConfigurationProperties(prefix = "app.supplier-suggestion")
public record SupplierSuggestionProperties(Integer minReceipts) {

    public SupplierSuggestionProperties {
        minReceipts = minReceipts == null ? 3 : minReceipts;
    }
}
