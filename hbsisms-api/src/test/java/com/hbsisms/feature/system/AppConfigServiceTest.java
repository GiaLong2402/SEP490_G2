package com.hbsisms.feature.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.inventory.MinShelfLife;
import com.hbsisms.feature.inventory.QtyTolerance;
import com.hbsisms.feature.user.UserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AppConfigServiceTest {

    @Mock
    private AppConfigRepository appConfigRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private AppConfigInventorySeeder appConfigInventorySeeder;

    private AppConfigService service;

    @BeforeEach
    void setUp() {
        service = new AppConfigService(
                appConfigRepository, userRepository, auditLogService, new ObjectMapper(), appConfigInventorySeeder);
    }

    @Test
    void lowStockThreshold_usesDefaultWhenMissing() {
        when(appConfigRepository.findById(AppConfigService.LOW_STOCK_THRESHOLD)).thenReturn(Optional.empty());

        assertThat(service.lowStockThreshold()).isEqualTo(AppConfigService.DEFAULT_LOW_STOCK_THRESHOLD);
    }

    @Test
    void alwaysFreeShipMaxKm_usesDefaultWhenMissing() {
        when(appConfigRepository.findById(AppConfigService.ALWAYS_FREE_SHIP_MAX_KM)).thenReturn(Optional.empty());

        assertThat(service.alwaysFreeShipMaxKm()).isEqualTo(AppConfigService.DEFAULT_ALWAYS_FREE_SHIP_MAX_KM);
    }

    @Test
    void expiryWarningDays_readsConfiguredInt() {
        AppConfig row = new AppConfig();
        row.setKey(AppConfigService.EXPIRY_WARNING_DAYS);
        row.setValue("7");
        when(appConfigRepository.findById(AppConfigService.EXPIRY_WARNING_DAYS)).thenReturn(Optional.of(row));

        assertThat(service.expiryWarningDays()).isEqualTo(7);
    }

    @Test
    void rawReceiptTolerance_readsConfigAndFallsBackToDefault() {
        when(appConfigRepository.findById(any())).thenReturn(Optional.empty());
        when(appConfigRepository.findById(AppConfigService.RAW_RECEIPT_TOLERANCE_COLD))
                .thenReturn(Optional.of(intRow(AppConfigService.RAW_RECEIPT_TOLERANCE_COLD, "5")));

        assertThat(service.rawReceiptTolerance()).isEqualTo(new QtyTolerance(5, 1, 0, 0));
    }

    @Test
    void rawReceiptTolerance_mustBeBetween0And10() {
        AppConfig row = intRow(AppConfigService.RAW_RECEIPT_TOLERANCE_TRAY, "0");
        when(appConfigRepository.findById(row.getKey())).thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.update(row.getKey(), "11", null)).hasMessageContaining("từ 0 đến 10%");
        assertThat(row.getValue()).isEqualTo("0");
        service.update(row.getKey(), "10", null);
        assertThat(row.getValue()).isEqualTo("10");
    }

    @Test
    void rawReceiptMaxLateDays_mustBeBetween0And30() {
        AppConfig row = intRow(AppConfigService.RAW_RECEIPT_MAX_LATE_DAYS, "2");
        when(appConfigRepository.findById(row.getKey())).thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.update(row.getKey(), "31", null)).hasMessageContaining("từ 0 đến 30");
        service.update(row.getKey(), "0", null);
        assertThat(service.rawReceiptMaxLateDays()).isZero();
    }

    @Test
    void rawReceiptMinShelfLife_readsConfig_mustBeBetween0And365() {
        AppConfig row = intRow(AppConfigService.RAW_RECEIPT_MIN_SHELF_LIFE_COLD, "5");
        when(appConfigRepository.findById(any())).thenReturn(Optional.empty());
        when(appConfigRepository.findById(row.getKey())).thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.update(row.getKey(), "366", null)).hasMessageContaining("từ 0 đến 365");
        assertThatThrownBy(() -> service.update(row.getKey(), "1/3", null)).hasMessageContaining("số nguyên");
        service.update(row.getKey(), "7", null);
        assertThat(service.rawReceiptMinShelfLife()).isEqualTo(new MinShelfLife(7, 30));
    }

    private static AppConfig intRow(String key, String value) {
        AppConfig row = new AppConfig();
        row.setKey(key);
        row.setValue(value);
        row.setValueType("int");
        return row;
    }

    @Test
    void getInt_fallsBackWhenValueInvalid() {
        AppConfig row = new AppConfig();
        row.setKey("x");
        row.setValue("abc");
        when(appConfigRepository.findById("x")).thenReturn(Optional.of(row));

        assertThat(service.getInt("x", 9)).isEqualTo(9);
    }

    @Test
    void listAll_mapsRows() {
        AppConfig row = new AppConfig();
        row.setKey(AppConfigService.EXPIRY_WARNING_DAYS);
        row.setValue("5");
        row.setValueType("int");
        row.setDescription("Số ngày cảnh báo");
        when(appConfigRepository.findAllByOrderByKeyAsc()).thenReturn(List.of(row));

        assertThat(service.listAll()).hasSize(1);
        assertThat(service.listAll().get(0).key()).isEqualTo(AppConfigService.EXPIRY_WARNING_DAYS);
    }

    @Test
    void update_rejectsInvalidInt() {
        AppConfig row = new AppConfig();
        row.setKey(AppConfigService.EXPIRY_WARNING_DAYS);
        row.setValueType("int");
        when(appConfigRepository.findById(AppConfigService.EXPIRY_WARNING_DAYS)).thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.update(AppConfigService.EXPIRY_WARNING_DAYS, "-1", 1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("số nguyên");
    }

    @Test
    void update_savesAndAudits() {
        AppConfig row = new AppConfig();
        row.setKey(AppConfigService.EXPIRY_WARNING_DAYS);
        row.setValue("5");
        row.setValueType("int");
        when(appConfigRepository.findById(AppConfigService.EXPIRY_WARNING_DAYS)).thenReturn(Optional.of(row));
        when(userRepository.findById(1L)).thenReturn(Optional.empty());

        service.update(AppConfigService.EXPIRY_WARNING_DAYS, "3", 1L);

        assertThat(row.getValue()).isEqualTo("3");
        verify(appConfigRepository).save(row);
        verify(auditLogService).record(eq(1L), eq("update"), eq("app_config"), isNull(), any());
    }
}
