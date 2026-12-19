package com.hbsisms.feature.sales;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Nhắc / tự hủy đơn đặt trước quá hạn tất toán (mỗi 10 phút). */
@Component
@ConditionalOnProperty(name = "app.sales.settlement-expire-job.enabled", havingValue = "true", matchIfMissing = true)
public class SettlementExpireScheduler {

    private final PreorderFulfillmentService preorderFulfillmentService;

    public SettlementExpireScheduler(PreorderFulfillmentService preorderFulfillmentService) {
        this.preorderFulfillmentService = preorderFulfillmentService;
    }

    @Scheduled(cron = "${app.sales.settlement-expire-job.cron:0 */10 * * * *}")
    public void tick() {
        preorderFulfillmentService.expireOverdueSettlements();
    }
}
