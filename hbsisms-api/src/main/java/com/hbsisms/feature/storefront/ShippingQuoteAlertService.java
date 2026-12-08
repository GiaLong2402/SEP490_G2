package com.hbsisms.feature.storefront;

import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.system.StaffNotifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Ghi cảnh báo Sales ở transaction riêng khi khách đồng ý nhưng hold đã mất. */
@Service
public class ShippingQuoteAlertService {

    private final StaffNotifier staffNotifier;

    public ShippingQuoteAlertService(StaffNotifier staffNotifier) {
        this.staffNotifier = staffNotifier;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyHoldLost(SalesOrder order) {
        String code = order == null || order.getCode() == null ? "" : order.getCode();
        Long id = order == null ? null : order.getId();
        staffNotifier.notifySalesOps(
                "shipping-quote-stock-lost",
                "Đơn báo cước đã mất hold",
                "Khách đồng ý cước đơn #" + code + " nhưng hàng không còn được giữ đủ. Sales cần xử lý.",
                id == null ? "/orders" : "/orders/" + id);
    }
}
