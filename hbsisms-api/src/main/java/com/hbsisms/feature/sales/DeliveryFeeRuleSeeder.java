package com.hbsisms.feature.sales;

import java.math.BigDecimal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Seed bảng phí giao mặc định theo bậc km (phan-tich-dau-viec). */
@Slf4j
@Component
@Order(41)
public class DeliveryFeeRuleSeeder implements ApplicationRunner {

    private final DeliveryFeeRuleRepository repository;

    public DeliveryFeeRuleSeeder(DeliveryFeeRuleRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (repository.count() > 0) {
            return;
        }
        save(bd("0"), bd("8"), bd("20000"), bd("0"), 10);
        save(bd("8"), bd("15"), bd("35000"), bd("0"), 20);
        save(bd("15"), bd("30"), bd("50000"), bd("0"), 30);
        save(bd("30"), null, bd("50000"), bd("2000"), 40);
        log.info("Seeded default delivery_fee_rule tiers");
    }

    private void save(BigDecimal from, BigDecimal to, BigDecimal fee, BigDecimal perKmOver, int sort) {
        DeliveryFeeRule rule = new DeliveryFeeRule();
        rule.setFromKm(from);
        rule.setToKm(to);
        rule.setFee(fee);
        rule.setPerKmOver(perKmOver);
        rule.setActive(true);
        rule.setSortOrder(sort);
        repository.save(rule);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
