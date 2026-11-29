package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.role.RoleRepository;
import com.hbsisms.feature.system.Notification;
import com.hbsisms.feature.system.NotificationRepository;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.feature.user.UserType;
import com.hbsisms.security.TokenService;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Sale tạo đơn hộ khách có tài khoản portal → chuông {@code order-confirmed}.
 * Dùng {@link TokenService} (không phụ thuộc mật khẩu admin local).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it-external")
class StaffOrderNotifyApiIntegrationTest {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    private static final AtomicInteger SEQ = new AtomicInteger(1);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private CustomerRepository customerRepository;
    @Autowired
    private ProductVariantRepository productVariantRepository;
    @Autowired
    private StockRepository stockRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private NotificationRepository notificationRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private TokenService tokenService;

    private String salesToken;
    private Customer customer;
    private ProductVariant variant;
    private AppUser portalUser;

    @BeforeEach
    void setUp() {
        AppUser sales = createStaffUser("sales_notify_it_", DefaultRoles.SALES);
        salesToken = tokenService.issue(sales).value();

        customer = customerRepository.findAll().stream()
                .filter(c -> "KH-001".equals(c.getCode()) || c.getCustomerType() != null)
                .filter(Customer::isActive)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Cần ít nhất một khách active (KH-001)"));

        portalUser = createPortalUser();
        Customer linked = customerRepository.findWithAccountById(customer.getId()).orElse(customer);
        linked.setAccountUser(portalUser);
        customerRepository.save(linked);

        LocalDate today = LocalDate.now();
        variant = productVariantRepository.findAll().stream()
                .filter(ProductVariant::isActive)
                .filter(v -> stockRepository.sumAvailableByVariantExcludingExpired(v.getId(), today) > 0)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Cần quy cách còn tồn khả dụng"));
    }

    @Test
    void createOrder_notifiesPortalCustomerWhenStaffCreatesOnBehalf() throws Exception {
        MvcResult created = mockMvc.perform(post("/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, bearer(salesToken))
                        .content(objectMapper.writeValueAsString(orderBody(1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.matchesPattern("SO-\\d{4}-\\d{4}")))
                .andReturn();

        JsonNode order = objectMapper.readTree(created.getResponse().getContentAsString());
        String code = order.get("code").asText();

        List<Notification> notes = notificationRepository.findTop30ByUser_IdOrderByCreatedAtDesc(portalUser.getId());
        assertThat(notes)
                .anySatisfy(n -> {
                    assertThat(n.getType()).isEqualTo("order-confirmed");
                    assertThat(n.getTitle()).contains("Đơn hàng mới");
                    assertThat(n.getBody()).contains(code);
                    assertThat(n.getLink()).isEqualTo("/don-hang/" + code);
                    assertThat(n.isRead()).isFalse();
                });

        String portalToken = tokenService.issue(portalUser).value();
        mockMvc.perform(get("/notifications").header(HttpHeaders.AUTHORIZATION, bearer(portalToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.type == 'order-confirmed' && @.link == '/don-hang/" + code + "')]")
                        .exists());
    }

    private AppUser createStaffUser(String prefix, String roleCode) {
        String suffix = SEQ.getAndIncrement() + "_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser user = new AppUser();
        user.setUsername(prefix + suffix);
        user.setFullName("Staff IT " + suffix);
        user.setPhone("09" + String.format("%08d", Math.floorMod((prefix + suffix).hashCode(), 100_000_000)));
        user.setPasswordHash(passwordEncoder.encode("Passw0rd!"));
        user.setUserType(UserType.STAFF);
        user.setRole(roleRepository.findByCode(roleCode).orElseThrow());
        user.setActive(true);
        return userRepository.save(user);
    }

    private AppUser createPortalUser() {
        String suffix = SEQ.getAndIncrement() + "_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser user = new AppUser();
        user.setUsername("portal_notify_it_" + suffix);
        user.setFullName("Portal IT " + suffix);
        user.setPhone("08" + String.format("%08d", Math.floorMod(suffix.hashCode(), 100_000_000)));
        user.setPasswordHash(passwordEncoder.encode("Passw0rd!"));
        user.setUserType(UserType.CUSTOMER);
        user.setRole(roleRepository.findByCode(DefaultRoles.CUSTOMER).orElseThrow());
        user.setActive(true);
        return userRepository.save(user);
    }

    private Map<String, Object> orderBody(int qty) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("variantId", variant.getId());
        line.put("unit", "pack");
        line.put("qty", qty);
        line.put("manualPrice", null);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("customerId", customer.getId());
        body.put("orderType", "retail");
        body.put("channel", "phone");
        body.put("paymentMethod", "cash");
        body.put("fulfillmentMethod", "pickup");
        body.put("shipAddressId", null);
        body.put("shippingFee", 0);
        body.put("discountTotal", 0);
        body.put("voucherCode", null);
        body.put("note", "IT staff order notify");
        body.put("lines", List.of(line));
        return body;
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
