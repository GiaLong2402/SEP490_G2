package com.hbsisms.feature.supplier;

import com.hbsisms.common.persistence.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.EnumSet;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Nhà cung cấp nguyên liệu (tàu, chợ, đại lý…). Không xóa, chỉ ngừng hợp tác để giữ lịch sử phiếu nhập. */
@Entity
@Table(name = "supplier")
@Getter
@Setter
@NoArgsConstructor
public class Supplier extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    /** NCC-001, NCC-002… */
    @Column(nullable = false, unique = true, length = 20)
    private String code;

    @Column(nullable = false, length = 160)
    private String name;

    /** Tên bỏ dấu, viết thường, gộp khoảng trắng: chặn trùng kiểu "Hòa Bình" / "hoa binh". */
    @Column(name = "name_key", nullable = false, unique = true, length = 160)
    private String nameKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "supplier_type", nullable = false, length = 20)
    private SupplierType supplierType = SupplierType.OTHER;

    @Column(length = 120)
    private String contactName;

    @Column(length = 20)
    private String phone;

    @Column(length = 120)
    private String email;

    @Column(length = 20)
    private String taxCode;

    @Column(length = 300)
    private String address;

    @Column(columnDefinition = "text")
    private String note;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    /** Nhóm hàng nhà cung cấp bán (Kho lạnh / Khay / Túi / Gia vị); trống = chưa phân nhóm. */
    @Convert(converter = GoodsGroupsConverter.class)
    @Column(name = "goods_groups", length = 60)
    private Set<GoodsGroup> goodsGroups = EnumSet.noneOf(GoodsGroup.class);

    /** Cùng cột {@code goods_groups} ở dạng chữ, chỉ để lọc danh sách theo nhóm (không ghi). */
    @Column(name = "goods_groups", insertable = false, updatable = false)
    @Setter(lombok.AccessLevel.NONE)
    @Getter(lombok.AccessLevel.NONE)
    private String goodsGroupsText;
}
