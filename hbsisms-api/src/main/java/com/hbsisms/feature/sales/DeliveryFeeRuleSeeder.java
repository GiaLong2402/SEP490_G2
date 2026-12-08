package com.hbsisms.feature.sales;

import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Seed / migrate bảng phí giao: nhân viên (0–30) + nhà xe (30–max_delivery_km). */
@Slf4j
@Component
@Order(41)
public class DeliveryFeeRuleSeeder implements ApplicationRunner {

    private final DeliveryFeeRuleRepository repository;
    private final AppConfigService appConfigService;
    private final DeliveryFeeRuleAdminService feeRuleAdminService;

    public DeliveryFeeRuleSeeder(
            DeliveryFeeRuleRepository repository,
            AppConfigService appConfigService,
            DeliveryFeeRuleAdminService feeRuleAdminService) {
        this.repository = repository;
        this.appConfigService = appConfigService;
        this.feeRuleAdminService = feeRuleAdminService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        BigDecimal maxTo = maxDeliveryToKm();
        if (repository.count() == 0) {
            int handoff = Math.max(0, appConfigService.busHandoffKm());
            BigDecimal handoffKm = BigDecimal.valueOf(handoff > 0 ? handoff : 30);
            save(bd("0"), bd("8"), bd("20000"), bd("0"), DeliveryFeeHandler.SHOP, false, null, 10);
            save(bd("8"), bd("15"), bd("35000"), bd("0"), DeliveryFeeHandler.SHOP, false, null, 20);
            save(bd("15"), handoffKm, bd("50000"), bd("0"), DeliveryFeeHandler.SHOP, false, null, 30);
            save(
                    handoffKm,
                    maxTo,
                    bd("50000"),
                    bd("0"),
                    DeliveryFeeHandler.BUS,
                    true,
                    "Người nhận trả cước thẳng cho nhà xe khi nhận hàng.",
                    40);
            log.info("Seeded default delivery_fee_rule tiers (SHOP + BUS to {})", maxTo);
            return;
        }
        int n = feeRuleAdminService.syncBusTiersToMaxDeliveryKm();
        if (n > 0) {
            log.info("Repaired {} far delivery_fee_rule tier(s) → BUS to {}", n, maxTo);
        }
    }

    private BigDecimal maxDeliveryToKm() {
        Integer maxKm = appConfigService.maxDeliveryKmOrNull();
        int value = maxKm != null && maxKm > 0 ? maxKm : 150;
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    private void save(
            BigDecimal from,
            BigDecimal to,
            BigDecimal fee,
            BigDecimal perKmOver,
            DeliveryFeeHandler handler,
            boolean customerPaysCarrier,
            String note,
            int sort) {
        DeliveryFeeRule rule = new DeliveryFeeRule();
        rule.setFromKm(from);
        rule.setToKm(to);
        rule.setFee(fee);
        rule.setPerKmOver(perKmOver);
        rule.setHandler(handler);
        rule.setCustomerPaysCarrier(customerPaysCarrier);
        rule.setNote(note);
        rule.setActive(true);
        rule.setSortOrder(sort);
        repository.save(rule);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
