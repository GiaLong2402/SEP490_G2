package com.hbsisms.feature.sales;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Hết hạn báo giá cước nhà xe mỗi phút. */
@Component
@ConditionalOnProperty(
        name = "app.sales.bus-shipping-quote-expire-job.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class BusShippingQuoteExpireScheduler {

    private final BusShippingQuoteExpireService expireService;

    public BusShippingQuoteExpireScheduler(BusShippingQuoteExpireService expireService) {
        this.expireService = expireService;
    }

    @Scheduled(cron = "${app.sales.bus-shipping-quote-expire-job.cron:0 * * * * *}")
    public void tick() {
        expireService.expireOverdueQuotes();
    }
}
