package com.hbsisms.feature.customer;

import com.hbsisms.common.persistence.AuditableEntity;
import com.hbsisms.feature.user.AppUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

/** A buyer: B2C individual or B2B business. Không còn công nợ / hạn mức. */
@Entity
@DynamicUpdate
@Table(name = "customer", indexes = @Index(name = "idx_customer_account", columnList = "account_user_id"))
@Getter
@Setter
@NoArgsConstructor
public class Customer extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CustomerType customerType = CustomerType.B2C;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 160)
    private String email;

    @Column(length = 20)
    private String phone;

    /** MST — B2B only. */
    @Column(length = 20)
    private String taxCode;

    @Column(length = 160)
    private String contactName;

    @Column(length = 20)
    private String contactPhone;

    /** Login account for the B2C portal. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_user_id")
    private AppUser accountUser;

    /**
     * {@code false} = khách đã khóa. Module bán hàng phải từ chối tạo đơn mới / báo giá
     * khi khách không còn hoạt động.
     */
    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(columnDefinition = "text")
    private String note;

    @Version
    @Column(nullable = false)
    private long version;
}
