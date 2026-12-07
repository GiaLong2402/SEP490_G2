package com.hbsisms.feature.sales;

import com.hbsisms.common.text.Strings;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Danh bạ nhà xe / đơn vị gửi hàng (config giao hàng). */
@Entity
@Table(name = "shipping_carrier")
@Getter
@Setter
@NoArgsConstructor
public class ShippingCarrier {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    /** Tên hiển thị, vd. «Nhà xe Hải Âu». */
    @Column(nullable = false, length = 160)
    private String name;

    /** Tuyến ngắn, vd. «HN - HP» — ghép vào tên khi gán giao. */
    @Column(length = 80)
    private String route;

    @Column(length = 20)
    private String phone;

    @Column(length = 500)
    private String note;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    /** Snapshot tên khi bắt đầu giao: «Nhà xe Hải Âu (HN - HP)». */
    public String displayName() {
        String n = Strings.trimToNull(name);
        if (n == null) {
            return "";
        }
        String r = Strings.trimToNull(route);
        return r == null ? n : n + " (" + r + ")";
    }
}
