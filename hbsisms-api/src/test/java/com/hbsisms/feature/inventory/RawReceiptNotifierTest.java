package com.hbsisms.feature.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.role.AppRole;
import com.hbsisms.feature.supplier.Supplier;
import com.hbsisms.feature.system.NotificationRepository;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
class RawReceiptNotifierTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private NotificationService notificationService;
    @Mock
    private NotificationRepository notificationRepository;
    @Mock
    private GoodsReceiptRepository goodsReceiptRepository;
    @Mock
    private com.hbsisms.feature.system.AppConfigService appConfigService;

    private RawReceiptNotifier notifier;
    private AppUser owner;
    private AppUser keeper;
    private AppUser keeper2;
    private GoodsReceipt receipt;

    @BeforeEach
    void setUp() {
        notifier = new RawReceiptNotifier(userRepository, notificationService, notificationRepository,
                goodsReceiptRepository, new RawReceiptProperties(false, false), appConfigService, Clock.fixed(Instant.parse("2026-12-14T03:00:00Z"), ZoneOffset.UTC));
        lenient().when(appConfigService.rawReceiptMaxLateDays()).thenReturn(2);
        owner = user(1L, "Chị Hòa", "owner");
        keeper = user(2L, "Anh Kho", "warehouse");
        keeper2 = user(3L, "Anh Kho Hai", "warehouse");
        lenient().when(userRepository.findByRole_CodeAndActiveTrue("owner")).thenReturn(List.of(owner));
        lenient().when(userRepository.findByRole_CodeAndActiveTrue("warehouse")).thenReturn(List.of(keeper, keeper2));
        Supplier supplier = new Supplier();
        supplier.setName("Chợ đầu mối");
        receipt = new GoodsReceipt();
        ReflectionTestUtils.setField(receipt, "id", 123L);
        receipt.setCode("PN-0123");
        receipt.setSupplier(supplier);
        receipt.setExpectedDate(LocalDate.of(2026, 12, 11));
    }

    @Test
    void created_goesToTheOtherSide() {
        notifier.created(receipt, 3, null, keeper);
        verify(notificationService).notifyUser(eq(owner), eq("raw-receipt-created"), any(),
                eq("Anh Kho đã tạo phiếu PN-0123 để nhập 3 nguyên liệu từ nhà cung cấp Chợ đầu mối."
                        + " Ngày hẹn giao: 11/12/2026."),
                eq("/receipts/123"));

        notifier.created(receipt, 3, null, owner);
        verify(notificationService).notifyUser(eq(keeper), any(), any(), any(), any());
        verify(notificationService).notifyUser(eq(keeper2), any(), any(), any(), any());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void created_compensation_tellsWarehouseWhichReceiptItIsFor() {
        GoodsReceipt original = new GoodsReceipt();
        original.setCode("PN-0100");
        notifier.created(receipt, 1, original, owner);
        String body = "Chị Hòa đã tạo phiếu PN-0123 để nhập 1 nguyên liệu từ nhà cung cấp Chợ đầu mối."
                + " Ngày hẹn giao: 11/12/2026. Phiếu này bù phần giao thiếu của phiếu PN-0100.";
        verify(notificationService).notifyUser(
                eq(keeper), any(), eq("Phiếu nhập bù phần giao thiếu"), eq(body), eq("/receipts/123"));
        verify(notificationService).notifyUser(eq(keeper2), any(), any(), eq(body), any());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void completed_tellsOwnerAndOtherCreator_withTotalAndDifferences() {
        receipt.setReceivedBy(keeper2);
        receipt.setDeliveryStatus(DeliveryStatus.LATE);
        receipt.setDeliveryDays(3);
        receipt.setDeliveredOn(LocalDate.of(2026, 12, 13));

        GoodsReceiptLine over = line("Mực", "5", "5", "200000");
        over.setQtyDelivered(new BigDecimal("6"));
        over.setQtyExcessPending(new BigDecimal("1"));
        notifier.completed(receipt, List.of(line("Cá thu", "10", "8.5", "100000"), over,
                // Lệch đúng 2% → trong mức cho phép, không nêu.
                line("Tôm", "10", "9.8", "0")),
                null, "Hàng về ngoài giờ làm", keeper);

        String body = "Anh Kho đã nhập kho phiếu PN-0123 từ nhà cung cấp Chợ đầu mối. Tổng tiền: 1.850.000 đồng."
                + " Nhập muộn, hàng về từ ngày 13/12/2026."
                + " Lệch số lượng so với số đặt: Cá thu thiếu 1,5 kg (đặt 10 kg, giao 8,5 kg);"
                + " Mực dư 1 kg (đặt 5 kg, giao 6 kg)."
                + " Nhà cung cấp giao trễ 3 ngày. Ghi chú: Hàng về ngoài giờ làm."
                + " Phần dư chưa vào tồn kho: Mực 1 kg. Chủ cửa hàng mở phiếu để chọn nhập thêm hoặc không lấy."
                + " Chủ cửa hàng mở phiếu để chọn lập phiếu bù hoặc chấp nhận thiếu.";
        verify(notificationService).notifyUser(
                eq(owner), any(), eq("Nhà cung cấp giao thiếu và giao dư hàng"), eq(body), eq("/receipts/" + receipt.getId()));
        verify(notificationService).notifyUser(eq(keeper2), any(), any(), eq(body), any());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void completed_byOwnerOnOwnReceipt_notifiesNobody() {
        receipt.setReceivedBy(owner);
        notifier.completed(receipt, List.of(line("Cá thu", "10", "10", "100000")), null, null, owner);
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void completed_compensation_tellsOwnerWhichReceiptAndWhetherEnough() {
        GoodsReceipt original = new GoodsReceipt();
        original.setCode("PN-0100");
        notifier.completed(receipt, List.of(line("Cá thu", "5", "5", "100000")), original, null, keeper);
        verify(notificationService).notifyUser(eq(owner), any(), eq("Phiếu bù đã nhập kho đủ hàng"),
                eq("Anh Kho đã nhập kho phiếu bù PN-0123 từ nhà cung cấp Chợ đầu mối. Tổng tiền: 500.000 đồng."
                        + " Phiếu này bù phần giao thiếu của phiếu PN-0100, đã giao đủ."), any());

        notifier.completed(receipt, List.of(line("Cá thu", "5", "3", "100000")), original, null, keeper);
        verify(notificationService).notifyUser(eq(owner), any(), eq("Nhà cung cấp giao thiếu hàng"),
                org.mockito.ArgumentMatchers.contains("của phiếu PN-0100, nhưng vẫn giao thiếu."), any());
    }

    @Test
    void shortAccepted_tellsWarehouse() {
        notifier.shortAccepted(receipt, List.of("Cá thu 5 kg"), "Kho còn đủ", owner);
        verify(notificationService).notifyUser(eq(keeper), eq("raw-receipt-short-accepted"), any(),
                eq("Chị Hòa chấp nhận phần giao thiếu của phiếu PN-0123: Cá thu 5 kg."
                        + " Cửa hàng không nhập bù phần này. Lý do: Kho còn đủ."), eq("/receipts/123"));
    }

    @Test
    void excessRejected_tellsWarehouseToReturnIt() {
        notifier.excessRejected(receipt, List.of("Cá thu 5 kg"), "Giá cao", owner);
        verify(notificationService).notifyUser(eq(keeper), eq("raw-receipt-excess-rejected"), any(),
                eq("Chị Hòa không lấy phần giao dư của phiếu PN-0123: Cá thu 5 kg."
                        + " Kho trả lại phần này cho nhà cung cấp Chợ đầu mối. Lý do: Giá cao."), eq("/receipts/123"));
        verify(notificationService).notifyUser(eq(keeper2), any(), any(), any(), any());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void excessReceived_tellsWarehouse() {
        notifier.excessReceived(receipt, List.of("Cá thu 3 kg"), List.of("Cá thu 2 kg"), owner);
        verify(notificationService).notifyUser(eq(keeper), eq("raw-receipt-excess"), any(),
                eq("Chị Hòa đã nhập thêm phần giao dư của phiếu PN-0123: Cá thu 3 kg. Không lấy Cá thu 2 kg."
                        + " Kho trả lại phần này cho nhà cung cấp Chợ đầu mối."), eq("/receipts/123"));
        verify(notificationService).notifyUser(eq(keeper2), any(), any(), any(), any());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void cancelled_includesReason() {
        notifier.cancelled(receipt, "Đặt nhầm", keeper);
        verify(notificationService).notifyUser(eq(owner), any(), any(), contains("Lý do: Đặt nhầm."), any());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void cancelled_becauseSupplierLate_saysHowLate() {
        receipt.setDeliveryStatus(DeliveryStatus.LATE);
        receipt.setDeliveryDays(3);
        notifier.cancelled(receipt, "Nhà cung cấp trễ", keeper);
        verify(notificationService).notifyUser(eq(owner), any(), any(),
                contains("Lý do: Nhà cung cấp trễ. Nhà cung cấp trễ hẹn 3 ngày."), any());
    }

    /** Hôm nay 14/12: mỗi mốc so với ngày hẹn có loại thông báo và câu chữ riêng, gửi cả kho và Chủ. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "2026-12-14 | raw-receipt-due-today  | Hôm nay nhà cung cấp Chợ đầu mối hẹn giao phiếu PN-0123.",
        "2026-12-13 | raw-receipt-late       | đã trễ 1 ngày mà hàng chưa về. Hãy gọi nhắc nhà cung cấp.",
        "2026-12-12 | raw-receipt-last-day   | Hôm nay là ngày cuối cùng được giao trễ.",
        "2026-12-11 | raw-receipt-past-limit | Cần hủy phiếu này và đặt nhà cung cấp khác.",
        "2026-12-01 | raw-receipt-past-limit | đã trễ 13 ngày và quá hạn giao."})
    void dueDates_notifyWarehouseAndOwner_byStage(LocalDate due, String type, String text) {
        receipt.setExpectedDate(due);
        when(goodsReceiptRepository.findPendingRawExpectedBefore(LocalDate.of(2026, 12, 15))).thenReturn(List.of(receipt));

        assertThat(notifier.notifyDueDates()).isEqualTo(1);

        for (AppUser user : List.of(owner, keeper, keeper2)) {
            verify(notificationService)
                    .notifyUser(eq(user), eq(type), any(), contains(text), eq("/receipts/123"));
        }
        verifyNoMoreInteractions(notificationService);
    }

    /** Phiếu trễ 3 ngày: cho trễ 3 ngày thì mới là ngày cuối, không phải quá hạn. */
    @Test
    void dueDates_followConfiguredLateDays() {
        when(appConfigService.rawReceiptMaxLateDays()).thenReturn(3);
        when(goodsReceiptRepository.findPendingRawExpectedBefore(LocalDate.of(2026, 12, 15))).thenReturn(List.of(receipt));

        assertThat(notifier.notifyDueDates()).isEqualTo(1);

        verify(notificationService).notifyUser(eq(owner), eq("raw-receipt-last-day"), any(), any(), eq("/receipts/123"));
    }

    @Test
    void dueDates_sameStageSentOnlyOnce() {
        when(goodsReceiptRepository.findPendingRawExpectedBefore(LocalDate.of(2026, 12, 15))).thenReturn(List.of(receipt));
        when(notificationRepository.existsByTypeAndLink("raw-receipt-past-limit", "/receipts/123"))
                .thenReturn(true);

        assertThat(notifier.notifyDueDates()).isZero();
        verifyNoMoreInteractions(notificationService);
    }

    private static GoodsReceiptLine line(String name, String expected, String received, String price) {
        RawMaterial material = new RawMaterial();
        material.setName(name);
        material.setUnit("kg");
        GoodsReceiptLine line = new GoodsReceiptLine();
        line.setRawMaterial(material);
        line.setQtyExpected(new BigDecimal(expected));
        line.setQtyReceived(new BigDecimal(received));
        line.setUnitPrice(new BigDecimal(price));
        return line;
    }

    private static AppUser user(long id, String name, String roleCode) {
        AppRole role = new AppRole();
        ReflectionTestUtils.setField(role, "code", roleCode);
        AppUser user = new AppUser();
        ReflectionTestUtils.setField(user, "id", id);
        user.setFullName(name);
        user.setRole(role);
        user.setActive(true);
        return user;
    }
}
