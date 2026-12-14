package com.hbsisms.feature.inventory;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RawLowStockNotifierTest {

    private static final String LINK = "/receipts?tab=raw&q=NVL-001";

    @Mock
    private UserRepository userRepository;
    @Mock
    private NotificationService notificationService;
    @Mock
    private GoodsReceiptLineRepository goodsReceiptLineRepository;

    private RawLowStockNotifier notifier;
    private AppUser owner;
    private AppUser keeper;
    private AppUser keeper2;

    @BeforeEach
    void setUp() {
        notifier = new RawLowStockNotifier(userRepository, notificationService, goodsReceiptLineRepository);
        owner = user(1L);
        keeper = user(2L);
        keeper2 = user(3L);
        lenient().when(userRepository.findByRole_CodeAndActiveTrue("owner")).thenReturn(List.of(owner));
        lenient().when(userRepository.findByRole_CodeAndActiveTrue("warehouse")).thenReturn(List.of(keeper, keeper2));
    }

    @Test
    void crossingDown_notifiesWarehouseAndOwner_exceptActor() {
        notifier.stockDecreased(squid("8", "20"), new BigDecimal("20"), keeper);

        String body = "Mực ống còn 8 kg, dưới mức đặt lại 20 kg. Hãy tạo phiếu nhập.";
        verify(notificationService).notifyUser(owner, "raw-low-stock", "Nguyên liệu sắp hết", body, LINK);
        verify(notificationService).notifyUser(keeper2, "raw-low-stock", "Nguyên liệu sắp hết", body, LINK);
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void crossingDown_withPendingReceipts_listsThem() {
        GoodsReceiptLine first = pending("PN-0175", "30");
        GoodsReceiptLine second = pending("PN-0180", "12.5");
        when(goodsReceiptLineRepository.findPendingByRawMaterial(7L)).thenReturn(List.of(first, second));

        notifier.stockDecreased(squid("0", "20"), new BigDecimal("25"), null);

        verify(notificationService).notifyUser(eq(owner), any(), any(),
                eq("Mực ống đã hết, dưới mức đặt lại 20 kg. Đã có phiếu PN-0175 đang chờ giao 30 kg,"
                        + " phiếu PN-0180 đang chờ giao 12,5 kg, hãy kiểm tra trước khi tạo thêm phiếu nhập."),
                eq(LINK));
    }

    /** Đã dưới mức từ trước, còn đúng bằng mức, còn trên mức, không đặt mức. */
    @ParameterizedTest
    @CsvSource({"19, 8, 20", "30, 20, 20", "30, 25, 20", "30, 0, "})
    void notCrossing_staysSilent(String before, String after, String level) {
        notifier.stockDecreased(squid(after, level), new BigDecimal(before), null);
        verifyNoInteractions(notificationService);
    }

    @Test
    void inactiveMaterial_staysSilent() {
        RawMaterial squid = squid("8", "20");
        squid.setActive(false);
        notifier.stockDecreased(squid, new BigDecimal("30"), null);
        verifyNoInteractions(notificationService);
    }

    private static RawMaterial squid(String onHand, String level) {
        RawMaterial material = new RawMaterial();
        ReflectionTestUtils.setField(material, "id", 7L);
        material.setCode("NVL-001");
        material.setName("Mực ống");
        material.setUnit("kg");
        material.setActive(true);
        material.setQtyOnHand(new BigDecimal(onHand));
        material.setReorderLevel(level == null ? null : new BigDecimal(level));
        return material;
    }

    private static GoodsReceiptLine pending(String code, String qty) {
        GoodsReceipt receipt = new GoodsReceipt();
        receipt.setCode(code);
        GoodsReceiptLine line = new GoodsReceiptLine();
        line.setReceipt(receipt);
        line.setQtyExpected(new BigDecimal(qty));
        return line;
    }

    private static AppUser user(long id) {
        AppUser user = new AppUser();
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}
