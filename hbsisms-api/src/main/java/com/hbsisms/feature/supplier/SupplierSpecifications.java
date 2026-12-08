package com.hbsisms.feature.supplier;

import com.hbsisms.common.text.Strings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.data.jpa.domain.Specification;

/** Bộ lọc danh sách nhà cung cấp: {@code GET /suppliers?q&status&type&group}. */
final class SupplierSpecifications {

    private static final char LIKE_ESCAPE = '\\';

    private SupplierSpecifications() {
    }

    static Specification<Supplier> search(String keyword, Boolean active, SupplierType type, GoodsGroup group) {
        List<Specification<Supplier>> specs = new ArrayList<>();
        String q = Strings.trimToNull(keyword);
        if (q != null) {
            specs.add(matchesKeyword(q));
        }
        if (active != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("active"), active));
        }
        if (type != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("supplierType"), type));
        }
        if (group != null) {
            // Cột lưu dạng "COLD,TRAY": tên nhóm không chứa nhau nên so chuỗi con là đủ.
            specs.add((root, query, cb) -> cb.like(root.get("goodsGroupsText"), "%" + group.name() + "%"));
        }
        return specs.isEmpty() ? (root, query, cb) -> cb.conjunction() : Specification.allOf(specs);
    }

    /** Tìm theo tên (có dấu hoặc không dấu), mã, SĐT, MST, người liên hệ. */
    private static Specification<Supplier> matchesKeyword(String keyword) {
        String pattern = "%" + Strings.escapeLike(keyword.toLowerCase(Locale.ROOT)) + "%";
        String key = SupplierService.nameKey(keyword);
        String keyPattern = key == null ? pattern : "%" + Strings.escapeLike(key) + "%";
        return (root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get("name")), pattern, LIKE_ESCAPE),
                cb.like(root.get("nameKey"), keyPattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get("code")), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get("phone")), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get("taxCode")), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get("contactName")), pattern, LIKE_ESCAPE));
    }
}
