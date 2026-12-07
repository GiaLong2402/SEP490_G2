package com.hbsisms.feature.sales;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Seed danh bạ nhà xe mẫu khi bảng trống. */
@Slf4j
@Component
@Order(42)
public class ShippingCarrierSeeder implements ApplicationRunner {

    private final ShippingCarrierRepository repository;

    public ShippingCarrierSeeder(ShippingCarrierRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (repository.count() > 0) {
            return;
        }
        repository.save(carrier("Nhà xe Hải Âu", "HN - HP", null, 10));
        repository.save(carrier("Nhà xe Hoàng Long", "HN - NB", null, 20));
        log.info("Seeded {} shipping carriers", repository.count());
    }

    private static ShippingCarrier carrier(String name, String route, String phone, int sortOrder) {
        ShippingCarrier row = new ShippingCarrier();
        row.setName(name);
        row.setRoute(route);
        row.setPhone(phone);
        row.setActive(true);
        row.setSortOrder(sortOrder);
        return row;
    }
}
