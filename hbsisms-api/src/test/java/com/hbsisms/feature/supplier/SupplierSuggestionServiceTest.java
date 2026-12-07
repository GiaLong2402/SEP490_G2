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
        service = new SupplierSuggestionService(
                supplierRepository, insightService, new SupplierSuggestionProperties(null, null, null, null, null));
    }

    @Test
    void ranksReliableSupplierFirst_lateLast_newSupplierUnranked() {
        Supplier reliable = supplier(1L, "NCC-001", true);
        Supplier cheapButLate = supplier(2L, "NCC-002", true);
        Supplier newcomer = supplier(3L, "NCC-003", true);
        Supplier stopped = supplier(4L, "NCC-004", false);
        List<GoodsReceiptLine> lines = new ArrayList<>();
        lines.addAll(buys(reliable, 3, "100", "110000"));
        lines.addAll(buys(cheapButLate, 3, "100", "100000"));
        lines.addAll(buys(newcomer, 1, "50", "90000"));
        lines.addAll(buys(stopped, 5, "100", "80000"));
        when(supplierRepository.purchasedLinesOfMaterial(7L)).thenReturn(lines);
        stats(1L, 1.0, 1.0);
        stats(2L, 0.5, 0.9);
        stats(3L, 1.0, 1.0);

        SupplierSuggestionResponse result = service.suggest(7L);

        assertThat(result.items()).extracting(Item::supplierCode).containsExactly("NCC-001", "NCC-002", "NCC-003");
        Item first = result.items().get(0);
        assertThat(first.status()).isEqualTo(Status.RANKED);
        assertThat(first.avgPrice()).isEqualByComparingTo("110000");
        // Giá rẻ nhất trong các NCC còn hợp tác là 90.000 (NCC-003): 50×1 + 30×(90/110) + 20×1 = 94,5.
        assertThat(first.score()).isEqualTo(94.5);
        assertThat(first.priceVsCheapest()).isCloseTo(0.2222, org.assertj.core.data.Offset.offset(0.001));
        assertThat(result.items().get(1).status()).isEqualTo(Status.OFTEN_LATE);
        Item last = result.items().get(2);
        assertThat(last.status()).isEqualTo(Status.INSUFFICIENT);
        assertThat(last.score()).isNull();
    }

    @Test
    void sameScore_cheaperFirst() {
        Supplier a = supplier(1L, "NCC-001", true);
        Supplier b = supplier(2L, "NCC-002", true);
        List<GoodsReceiptLine> lines = new ArrayList<>();
        lines.addAll(buys(a, 3, "10", "100000"));
        lines.addAll(buys(b, 3, "10", "100000"));
        when(supplierRepository.purchasedLinesOfMaterial(7L)).thenReturn(lines);
        stats(1L, 1.0, 1.0);
        stats(2L, 1.0, 1.0);

        assertThat(service.suggest(7L).items()).extracting(Item::score).containsExactly(100.0, 100.0);
    }

    private void stats(long supplierId, double onTime, double fill) {
        when(insightService.deliveryStats(supplierId))
                .thenReturn(new DeliveryStats(10, 0, 10, 0, 0, 0, onTime, null, fill));
        when(insightService.fillRate(supplierId)).thenReturn(fill);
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
