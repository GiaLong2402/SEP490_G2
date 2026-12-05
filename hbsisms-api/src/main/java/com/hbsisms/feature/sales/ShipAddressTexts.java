package com.hbsisms.feature.sales;

import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.customer.CustomerAddress;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Ghép địa chỉ giao thành một dòng text (snapshot / hiển thị). */
public final class ShipAddressTexts {

    private ShipAddressTexts() {}

    /** "Số nhà/đường, Phường, Tỉnh" (thiếu tỉnh thì lấy quận/huyện). */
    public static String format(CustomerAddress address) {
        if (address == null) {
            return null;
        }
        String area = Strings.trimToNull(address.getProvince()) != null
                ? address.getProvince()
                : address.getDistrict();
        String text = Stream.of(address.getLine1(), address.getWard(), area)
                .map(Strings::trimToNull)
                .filter(Objects::nonNull)
                .collect(Collectors.joining(", "));
        return text.isEmpty() ? null : text;
    }
}
