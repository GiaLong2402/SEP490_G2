package com.hbsisms.feature.storefront;

import com.hbsisms.feature.storefront.dto.StorePolicySettingsResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Chính sách công khai — guest xem được, không cần JWT. */
@RestController
@RequestMapping("/storefront")
public class StorePolicySettingsController {

    private final StorePolicySettingsService storePolicySettingsService;

    public StorePolicySettingsController(StorePolicySettingsService storePolicySettingsService) {
        this.storePolicySettingsService = storePolicySettingsService;
    }

    @GetMapping("/policy-settings")
    public StorePolicySettingsResponse policySettings() {
        return storePolicySettingsService.get();
    }
}
