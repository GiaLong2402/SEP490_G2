package com.hbsisms.feature.supplier;

import com.hbsisms.common.persistence.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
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
}
