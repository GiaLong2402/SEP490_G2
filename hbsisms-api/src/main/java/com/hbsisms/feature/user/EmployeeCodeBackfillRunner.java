package com.hbsisms.feature.user;

import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Gán mã NV-xxx cho staff đang thiếu {@code employeeCode} (một lần khi khởi động). */
@Slf4j
@Component
@Order(25)
public class EmployeeCodeBackfillRunner implements ApplicationRunner {

    private final UserRepository userRepository;

    public EmployeeCodeBackfillRunner(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<AppUser> missing = userRepository.findByUserTypeAndEmployeeCodeIsNullOrderByIdAsc(UserType.STAFF);
        if (missing.isEmpty()) {
            return;
        }
        List<String> existing = userRepository.findEmployeeCodesByPrefix(EmployeeCodeGenerator.PREFIX);
        int assigned = 0;
        for (AppUser user : missing) {
            String code = EmployeeCodeGenerator.nextCode(existing);
            user.setEmployeeCode(code);
            existing.add(code);
            assigned++;
        }
        userRepository.saveAll(missing);
        log.info("Backfilled employeeCode for {} staff account(s)", assigned);
    }
}
