package com.hbsisms.feature.supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.inventory.DeliveryStatus;
import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.inventory.RawMaterial;
import com.hbsisms.feature.inventory.RawReceiptProperties;
import com.hbsisms.feature.inventory.ReceiptStatus;
import com.hbsisms.feature.supplier.dto.SupplierPriceResponse;
import com.hbsisms.feature.supplier.dto.SupplierResponse;
import com.hbsisms.feature.supplier.dto.SupplierSummaryResponse;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class SupplierInsightServiceTest {

    /** 23/11/2026 10:00 giờ VN. */
    private static final Instant NOW = Instant.parse("2026-11-23T03:00:00Z");

    @Mock
    private SupplierRepository supplierRepository;
    @Mock
    private SupplierService supplierService;
    @Mock
    private com.hbsisms.feature.system.AppConfigService appConfigService;

    private SupplierInsightService service;
    private SupplierResponse supplier;

    @BeforeEach
    void setUp() {
        service = new SupplierInsightService(supplierRepository, supplierService, new RawReceiptProperties(false, false), appConfigService, Clock.fixed(NOW, ZoneOffset.UTC));
        org.mockito.Mockito.lenient().when(appConfigService.rawReceiptMaxLateDays()).thenReturn(2);
        supplier = new SupplierResponse(2L, "NCC-002", "Vựa hải sản Hải Phòng", SupplierType.MARKET, null, null, null,
                null, null, null, true, 0, null, null, null, List.of(), true);
    }

    @Test
    void summary_countsReceiptsByStatus_andDeliveryReliability() {
        Instant first = Instant.parse("2026-10-01T02:00:00Z");
        Instant lastDone = Instant.parse("2026-11-20T02:00:00Z");
        Instant lastPending = Instant.parse("2026-11-22T02:00:00Z");
        Instant cancelledAt = Instant.parse("2026-11-23T01:00:00Z");
        when(supplierService.get(2L)).thenReturn(supplier);
        when(supplierRepository.receiptStatusStats(2L)).thenReturn(List.of(
                new Object[] {ReceiptStatus.COMPLETED, 8L, first, lastDone},
                new Object[] {ReceiptStatus.PENDING, 2L, lastPending, lastPending},
                // Phiếu hủy không tính vào lần nhập đầu / gần nhất.
                new Object[] {ReceiptStatus.CANCELLED, 1L, cancelledAt, cancelledAt}));
        // Hôm nay 23/11, được trễ 2 ngày → chỉ tính phiếu hẹn trước 21/11.
        when(supplierRepository.countOverdue(2L, LocalDate.of(2026, 11, 21))).thenReturn(1L);
        when(supplierRepository.totalPurchased(2L)).thenReturn(new BigDecimal("4560000"));
        when(supplierRepository.deliveryStats(2L)).thenReturn(List.of(
                new Object[] {DeliveryStatus.EARLY, 1L, 2L},
                new Object[] {DeliveryStatus.ON_TIME, 5L, 0L},
                new Object[] {DeliveryStatus.LATE, 2L, 3L}));
        GoodsReceipt a = receipt(1L, "PN-0001", null, null);
        GoodsReceipt b = receipt(2L, "PN-0002", null, null);
        GoodsReceipt c = receipt(3L, "PN-0003", null, null);
        when(supplierRepository.completedRawLines(2L)).thenReturn(List.of(
                // Phiếu a: hai món thiếu quá 2% vẫn là một phiếu giao thiếu.
                qtyLine(a, "10", "9"), qtyLine(a, "10", "9.7"),
                // Phiếu b: một món dư quá 2%, một món thiếu đúng 2% (bình thường).
                qtyLine(b, "10", "10.3"), qtyLine(b, "10", "9.8"),
                // Phiếu c: không về món nào trong hai món → thiếu.
                qtyLine(c, "5", "0"), qtyLine(c, "5", "5")));
        when(supplierRepository.countCompletedWithoutDueDate(2L)).thenReturn(1L);

        SupplierSummaryResponse res = service.summary(2L);

        assertThat(res.supplier().code()).isEqualTo("NCC-002");
        assertThat(res.receiptCount()).isEqualTo(10);
        assertThat(res.completedCount()).isEqualTo(8);
        assertThat(res.pendingCount()).isEqualTo(2);
        assertThat(res.overdueCount()).isEqualTo(1);
        assertThat(res.cancelledCount()).isEqualTo(1);
        assertThat(res.totalAmount()).isEqualByComparingTo("4560000");
        assertThat(res.firstReceiptAt()).isEqualTo(first);
        assertThat(res.lastReceiptAt()).isEqualTo(lastPending);
        SupplierSummaryResponse.DeliveryStats d = res.delivery();
        assertThat(d.judged()).isEqualTo(8);
        assertThat(d.early()).isEqualTo(1);
        assertThat(d.onTime()).isEqualTo(5);
        assertThat(d.late()).isEqualTo(2);
        assertThat(d.shortDelivered()).isEqualTo(2);
        assertThat(d.overDelivered()).isEqualTo(1);
        // Không trễ = sớm + đúng hẹn = 6 / 8 phiếu đã giao (phiếu hủy không tính).
        assertThat(d.onTimeRate()).isEqualTo(6.0 / 8);
        // 2 lần trễ, tổng 3 ngày.
        assertThat(d.avgLateDays()).isEqualTo(1.5);
        // Phiếu đã nhập nhưng không hẹn ngày giao: không tính vào tỷ lệ, báo riêng.
        assertThat(d.noDueDate()).isEqualTo(1);
    }

    @Test
    void deliveryStats_shelfLifeRejected_isOneShortReceipt_andKeepsOnTimeRate() {
        when(supplierRepository.deliveryStats(2L)).thenReturn(List.<Object[]>of(new Object[] {DeliveryStatus.ON_TIME, 3L, 0L}));
        when(supplierRepository.completedRawLines(2L)).thenReturn(List.of(
                qtyLine(receipt(1L, "PN-0001", null, null), "10", "10"),
                qtyLine(receipt(2L, "PN-0002", null, null), "10", "10"),
                qtyLine(receipt(3L, "PN-0003", null, null), "10", "10")));
        when(supplierRepository.countShelfLifeRejected(2L)).thenReturn(1L);

        SupplierSummaryResponse.DeliveryStats d = service.deliveryStats(2L);

        assertThat(d.shortDelivered()).isEqualTo(1);
        // Ba phiếu đủ 100%, một phiếu 0%.
        assertThat(d.fillRate()).isEqualTo(0.75);
        assertThat(d.judged()).isEqualTo(3);
        assertThat(d.onTimeRate()).isEqualTo(1.0);
    }

    @Test
    void deliveryStats_onlyShelfLifeRejected_fillRateIsZero() {
        when(supplierRepository.deliveryStats(2L)).thenReturn(List.of());
        when(supplierRepository.countShelfLifeRejected(2L)).thenReturn(1L);

        SupplierSummaryResponse.DeliveryStats d = service.deliveryStats(2L);

        assertThat(d.fillRate()).isZero();
        assertThat(d.onTimeRate()).isNull();
    }

    @Test
    void summary_noReceiptsYet_ratesAreEmpty() {
        when(supplierService.get(2L)).thenReturn(supplier);
        when(supplierRepository.receiptStatusStats(2L)).thenReturn(List.of());
        when(supplierRepository.countOverdue(anyLong(), org.mockito.ArgumentMatchers.any())).thenReturn(0L);
        when(supplierRepository.totalPurchased(2L)).thenReturn(BigDecimal.ZERO);
        when(supplierRepository.deliveryStats(2L)).thenReturn(List.of());

        SupplierSummaryResponse res = service.summary(2L);

        assertThat(res.receiptCount()).isZero();
        assertThat(res.lastReceiptAt()).isNull();
        assertThat(res.delivery().judged()).isZero();
        assertThat(res.delivery().onTimeRate()).isNull();
        assertThat(res.delivery().avgLateDays()).isNull();
    }

    @Test
    void prices_groupByMaterial_latestFirst_withMinMaxAndQtyWeightedAverage() {
        when(supplierService.get(2L)).thenReturn(supplier);
        RawMaterial squid = material(3L, "NVL-003", "Mực ống", "kg");
        RawMaterial shrimp = material(4L, "NVL-004", "Tôm sú", "kg");
        GoodsReceipt r3 = receipt(30L, "PN-0030", LocalDate.of(2026, 11, 20), null);
        GoodsReceipt r2 = receipt(20L, "PN-0020", null, Instant.parse("2026-11-10T20:00:00Z"));
        GoodsReceipt r1 = receipt(10L, "PN-0010", LocalDate.of(2026, 11, 1), null);
        // Truy vấn trả mới nhất trước.
        when(supplierRepository.purchasedLines(2L)).thenReturn(List.of(
                line(r3, squid, "10", "200000"),
                line(r2, shrimp, "5", "300000"),
                line(r1, squid, "30", "180000")));

        List<SupplierPriceResponse> prices = service.prices(2L);

        assertThat(prices).extracting(SupplierPriceResponse::rawMaterialName).containsExactly("Mực ống", "Tôm sú");
        SupplierPriceResponse squidPrice = prices.get(0);
        assertThat(squidPrice.purchases()).isEqualTo(2);
        assertThat(squidPrice.totalQty()).isEqualByComparingTo("40");
        // 10 × 200.000 + 30 × 180.000
        assertThat(squidPrice.totalAmount()).isEqualByComparingTo("7400000");
        assertThat(squidPrice.lastPrice()).isEqualByComparingTo("200000");
        assertThat(squidPrice.lastPurchasedOn()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(squidPrice.lastReceiptCode()).isEqualTo("PN-0030");
        assertThat(squidPrice.minPrice()).isEqualByComparingTo("180000");
        assertThat(squidPrice.maxPrice()).isEqualByComparingTo("200000");
        // (10 × 200.000 + 30 × 180.000) / 40 = 185.000
        assertThat(squidPrice.avgPrice()).isEqualByComparingTo("185000");
        // Phiếu cũ chưa có ngày hàng về → lấy ngày nhập theo giờ VN (20:00Z ngày 10 = ngày 11 giờ VN).
        assertThat(prices.get(1).lastPurchasedOn()).isEqualTo(LocalDate.of(2026, 11, 11));
    }

    @Test
    void unknownSupplier_returns404_withoutQueryingStats() {
        when(supplierService.get(99L)).thenThrow(ApiException.notFound("Không tìm thấy nhà cung cấp"));

        assertThatThrownBy(() -> service.summary(99L)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.prices(99L)).isInstanceOf(ApiException.class);
        verify(supplierRepository, never()).receiptStatusStats(anyLong());
        verify(supplierRepository, never()).purchasedLines(anyLong());
    }

    private static RawMaterial material(long id, String code, String name, String unit) {
        RawMaterial m = new RawMaterial();
        ReflectionTestUtils.setField(m, "id", id);
        m.setCode(code);
        m.setName(name);
        m.setUnit(unit);
        return m;
    }

    private static GoodsReceipt receipt(long id, String code, LocalDate deliveredOn, Instant receivedAt) {
        GoodsReceipt r = new GoodsReceipt();
        ReflectionTestUtils.setField(r, "id", id);
        r.setCode(code);
        r.setStatus(ReceiptStatus.COMPLETED);
        r.setDeliveredOn(deliveredOn);
        r.setReceivedAt(receivedAt);
        return r;
    }

    private static GoodsReceiptLine qtyLine(GoodsReceipt receipt, String expected, String received) {
        GoodsReceiptLine l = line(receipt, material(3L, "NVL-003", "Mực ống", "kg"), received, "1000");
        l.setQtyExpected(new BigDecimal(expected));
        return l;
    }

    private static GoodsReceiptLine line(GoodsReceipt receipt, RawMaterial material, String qty, String price) {
        GoodsReceiptLine l = new GoodsReceiptLine();
        l.setReceipt(receipt);
        l.setRawMaterial(material);
        l.setQtyReceived(new BigDecimal(qty));
        l.setQtyExpected(new BigDecimal(qty));
        l.setUnitPrice(new BigDecimal(price));
        return l;
    }
}
