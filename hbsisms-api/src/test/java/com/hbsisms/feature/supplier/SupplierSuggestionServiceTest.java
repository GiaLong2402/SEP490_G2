package com.hbsisms.feature.supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.inventory.RawMaterial;
import com.hbsisms.feature.inventory.ReceiptStatus;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse.Item;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse.Status;
import com.hbsisms.feature.supplier.dto.SupplierSummaryResponse.DeliveryStats;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SupplierSuggestionServiceTest {

    @Mock
    private SupplierRepository supplierRepository;
    @Mock
    private SupplierInsightService insightService;

    private SupplierSuggestionService service;
    private final RawMaterial squid = material();
    private long receiptSeq = 1;

    @BeforeEach
    void setUp() {
        service = new SupplierSuggestionService(supplierRepository, insightService, new SupplierSuggestionProperties(null));
    }

    @Test
    void ranksByOnTimeRateDescending_newSupplierLast_inactiveHidden() {
        Supplier reliable = supplier(1L, "NCC-001", true);
        Supplier cheapButLate = supplier(2L, "NCC-002", true);
        Supplier newcomer = supplier(3L, "NCC-003", true);
        Supplier stopped = supplier(4L, "NCC-004", false);
        List<GoodsReceiptLine> lines = new ArrayList<>();
        lines.addAll(buys(cheapButLate, 3, "100", "100000"));
        lines.addAll(buys(reliable, 3, "100", "110000"));
        lines.addAll(buys(newcomer, 1, "50", "90000"));
        lines.addAll(buys(stopped, 5, "100", "80000"));
        when(supplierRepository.purchasedLinesOfMaterial(7L)).thenReturn(lines);
        onTime(1L, 1.0);
        onTime(2L, 0.5);
        onTime(3L, 1.0);

        SupplierSuggestionResponse result = service.suggest(7L);

        assertThat(result.minReceipts()).isEqualTo(3);
        assertThat(result.items()).extracting(Item::supplierCode).containsExactly("NCC-001", "NCC-002", "NCC-003");
        Item first = result.items().get(0);
        assertThat(first.status()).isEqualTo(Status.RANKED);
        assertThat(first.onTimeRate()).isEqualTo(1.0);
        assertThat(first.avgPrice()).isEqualByComparingTo("110000");
        // Rẻ hơn nhưng giao trễ nhiều hơn nên xếp sau.
        assertThat(result.items().get(1).status()).isEqualTo(Status.RANKED);
        // Mới mua 1 lần: chưa đủ dữ liệu, xếp cuối dù giao đúng hẹn và rẻ nhất.
        assertThat(result.items().get(2).status()).isEqualTo(Status.INSUFFICIENT);
    }

    @Test
    void supplierNotMarkedForMaterialGroup_isHidden() {
        Supplier seafood = supplier(1L, "NCC-001", true);
        Supplier packaging = supplier(2L, "NCC-002", true);
        packaging.setGoodsGroups(java.util.EnumSet.of(GoodsGroup.TRAY));
        List<GoodsReceiptLine> lines = new ArrayList<>();
        lines.addAll(buys(seafood, 3, "100", "110000"));
        lines.addAll(buys(packaging, 3, "100", "90000"));
        when(supplierRepository.purchasedLinesOfMaterial(7L)).thenReturn(lines);
        onTime(1L, 1.0);

        assertThat(service.suggest(7L).items()).extracting(Item::supplierCode).containsExactly("NCC-001");
    }

    @Test
    void sameOnTimeRate_cheaperAveragePriceFirst() {
        Supplier a = supplier(1L, "NCC-001", true);
        Supplier b = supplier(2L, "NCC-002", true);
        List<GoodsReceiptLine> lines = new ArrayList<>();
        lines.addAll(buys(a, 3, "10", "120000"));
        lines.addAll(buys(b, 3, "10", "100000"));
        when(supplierRepository.purchasedLinesOfMaterial(7L)).thenReturn(lines);
        onTime(1L, 0.8);
        onTime(2L, 0.8);

        assertThat(service.suggest(7L).items()).extracting(Item::supplierCode).containsExactly("NCC-002", "NCC-001");
    }

    @Test
    void avgPrice_isQuantityWeighted_sameAsSupplierDetailPage() {
        Supplier a = supplier(1L, "NCC-001", true);
        List<GoodsReceiptLine> lines = new ArrayList<>();
        // 10 kg × 20.000 + 2 kg × 50.000 = 300.000 / 12 kg = 25.000 (không phải trung bình cộng 35.000).
        lines.addAll(buys(a, 1, "10", "20000"));
        lines.addAll(buys(a, 1, "2", "50000"));
        when(supplierRepository.purchasedLinesOfMaterial(7L)).thenReturn(lines);
        onTime(1L, 1.0);

        assertThat(service.suggest(7L).items().get(0).avgPrice()).isEqualByComparingTo("25000");
    }

    private void onTime(long supplierId, double rate) {
        when(insightService.deliveryStats(supplierId))
                .thenReturn(new DeliveryStats(10, 0, 10, 0, 0, 0, rate, null, 1.0, 0));
    }

    private List<GoodsReceiptLine> buys(Supplier supplier, int times, String qty, String price) {
        List<GoodsReceiptLine> result = new ArrayList<>();
        for (int i = 0; i < times; i++) {
            GoodsReceipt r = new GoodsReceipt();
            ReflectionTestUtils.setField(r, "id", receiptSeq++);
            r.setCode("PN-" + r.getId());
            r.setStatus(ReceiptStatus.COMPLETED);
            r.setSupplier(supplier);
            r.setDeliveredOn(LocalDate.of(2026, 11, 1).plusDays(i));
            GoodsReceiptLine l = new GoodsReceiptLine();
            l.setReceipt(r);
            l.setRawMaterial(squid);
            l.setQtyExpected(new BigDecimal(qty));
            l.setQtyReceived(new BigDecimal(qty));
            l.setUnitPrice(new BigDecimal(price));
            result.add(l);
        }
        return result;
    }

    private static Supplier supplier(long id, String code, boolean active) {
        Supplier s = new Supplier();
        ReflectionTestUtils.setField(s, "id", id);
        s.setCode(code);
        s.setName("NCC " + id);
        s.setActive(active);
        s.setGoodsGroups(java.util.EnumSet.of(GoodsGroup.COLD));
        return s;
    }

    private static RawMaterial material() {
        RawMaterial m = new RawMaterial();
        ReflectionTestUtils.setField(m, "id", 7L);
        m.setCode("NL-MUC");
        m.setName("Mực");
        m.setUnit("kg");
        return m;
    }
}
