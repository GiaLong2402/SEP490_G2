package com.hbsisms.feature.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hbsisms.feature.costing.CostPeriod;
import com.hbsisms.feature.costing.CostPeriodRepository;
import com.hbsisms.feature.costing.CostPeriodStatus;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.role.RoleRepository;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.feature.user.UserType;
import com.hbsisms.security.TokenService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Long — tách một dòng phiếu nhập nguyên liệu thành nhiều lô khác NSX / HSD. Cần Docker (Testcontainers Postgres). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
@Transactional
class RawReceiptSplitLotApiIntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18-alpine");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RawMaterialRepository rawMaterialRepository;
    @Autowired
    private RawMaterialLotRepository rawMaterialLotRepository;
    @Autowired
    private RawMaterialStockService rawMaterialStockService;
    @Autowired
    private GoodsReceiptRepository goodsReceiptRepository;
    @Autowired
    private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private CostPeriodRepository costPeriodRepository;
    @Autowired
    private TokenService tokenService;

    private String token;
    private RawMaterial spice;
    private GoodsReceipt receipt;
    private GoodsReceiptLine line;

    @BeforeEach
    void setUp() {
        AppUser user = new AppUser();
        user.setUsername("kho_tach_lo");
        user.setFullName("Kho tách lô");
        user.setPhone("0700000123");
        user.setEmail("kho_tach_lo@test.vn");
        user.setPasswordHash("x");
        user.setUserType(UserType.STAFF);
        user.setActive(true);
        user.setRole(roleRepository.findByCode(DefaultRoles.WAREHOUSE).orElseThrow());
        token = tokenService.issue(userRepository.saveAndFlush(user)).value();

        // Nhập kho cần một kỳ giá vốn đang mở.
        CostPeriod period = new CostPeriod();
        period.setPeriodStart(TODAY.withDayOfMonth(1));
        period.setStatus(CostPeriodStatus.OPEN);
        period.setOpenedAt(Instant.now());
        costPeriodRepository.saveAndFlush(period);

        spice = new RawMaterial();
        spice.setCode("NL-GIA-VI-IT");
        spice.setName("Gia vị IT");
        spice.setUnit("kg");
        spice.setQtyOnHand(BigDecimal.ZERO);
        spice.setActive(true);
        spice = rawMaterialRepository.saveAndFlush(spice);

        receipt = new GoodsReceipt();
        receipt.setCode("PN-9901");
        receipt.setReceiptType(ReceiptType.RAW);
        receipt.setStatus(ReceiptStatus.PENDING);
        receipt.setExpectedDate(TODAY);
        receipt = goodsReceiptRepository.saveAndFlush(receipt);

        line = new GoodsReceiptLine();
        line.setReceipt(receipt);
        line.setRawMaterial(spice);
        line.setLineNo(1);
        line.setQtyExpected(BigDecimal.TEN);
        line = goodsReceiptLineRepository.saveAndFlush(line);
    }

    @Test
    void splitLine_createsOneLotEach_keepsStockTotal_andIssuesEarliestExpiryFirst() throws Exception {
        complete("""
                {"qty": 6, "mfgDate": "%s", "expDate": "%s"},
                {"qty": 4, "mfgDate": "%s", "expDate": "%s"}
                """.formatted(TODAY.minusDays(10), TODAY.plusDays(300), TODAY.minusDays(90), TODAY.plusDays(60)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("completed"))
                .andExpect(jsonPath("$.lines.length()").value(1))
                .andExpect(jsonPath("$.totalAmount").value(500000.0));

        String day = TODAY.format(DateTimeFormatter.ofPattern("yyMMdd"));
        List<RawMaterialLot> lots = rawMaterialLotRepository.findFefo(spice.getId(), true);
        assertThat(lots).extracting(RawMaterialLot::getLotCode)
                .containsExactly("NVL-" + day + "-02", "NVL-" + day + "-01");
        assertThat(lots.get(0).getQtyRemaining()).isEqualByComparingTo("4");
        assertThat(lots.get(0).getExpDate()).isEqualTo(TODAY.plusDays(60));
        assertThat(lots.get(1).getQtyRemaining()).isEqualByComparingTo("6");
        assertThat(lots).allSatisfy(lot -> {
            assertThat(lot.getUnitPrice()).isEqualByComparingTo("50000");
            assertThat(lot.getReceipt().getId()).isEqualTo(receipt.getId());
        });
        assertThat(rawMaterialRepository.findById(spice.getId()).orElseThrow().getQtyOnHand()).isEqualByComparingTo("10");

        // Xuất 5 kg: lấy hết lô 4 kg gần hết hạn trước, giá vốn bình quân không đổi.
        List<RawMaterialStockService.IssueSlice> slices = rawMaterialStockService.issueFefo(
                rawMaterialRepository.findById(spice.getId()).orElseThrow(), new BigDecimal("5"),
                RawMaterialStockService.REF_MATERIAL_ISSUE, 1L, null, "IT");
        assertThat(slices).extracting(s -> s.lot().getLotCode())
                .containsExactly("NVL-" + day + "-02", "NVL-" + day + "-01");
        assertThat(slices.get(0).qty()).isEqualByComparingTo("4");
        assertThat(slices.get(1).qty()).isEqualByComparingTo("1");
        assertThat(slices).allSatisfy(s -> assertThat(s.unitCost()).isEqualByComparingTo("50000"));
    }

    @Test
    void splitLine_sumDiffersFromReceived_returns400_andAddsNoStock() throws Exception {
        complete("{\"qty\": 6}, {\"qty\": 3}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("phải bằng số thực nhận")));
        complete("{\"qty\": 10}, {\"qty\": 0}").andExpect(status().isBadRequest());

        assertThat(rawMaterialLotRepository.findFefo(spice.getId(), false)).isEmpty();
        assertThat(receipt.getStatus()).isEqualTo(ReceiptStatus.PENDING);
    }

    private ResultActions complete(String lots) throws Exception {
        return mockMvc.perform(post("/goods-receipts/" + receipt.getId() + "/complete")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"lines": [{"lineId": %d, "qtyReceived": 10, "unitPrice": 50000, "lots": [%s]}]}
                        """.formatted(line.getId(), lots)));
    }
}
