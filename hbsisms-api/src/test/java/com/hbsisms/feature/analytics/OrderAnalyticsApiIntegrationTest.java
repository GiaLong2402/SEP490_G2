package com.hbsisms.feature.analytics;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.TokenService;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Duy — IT analytics order funnel / cancellations (Inter 4 #5–#6): auth reports + shape.
 * JWT phát qua {@link TokenService} (tránh rate-limit /auth/login). Postgres profile {@code it-external}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it-external")
class OrderAnalyticsApiIntegrationTest {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TokenService tokenService;
    @Autowired
    private UserRepository userRepository;

    private String adminToken;
    private String salesToken;

    @BeforeEach
    void setUp() {
        AppUser admin = userRepository
                .findByUsername("admin")
                .orElseThrow(() -> new IllegalStateException("Thiếu user admin trong DB IT"));
        adminToken = tokenService.issue(admin).value();

        AppUser sales = userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.SALES).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Thiếu user role sales trong DB IT"));
        salesToken = tokenService.issue(sales).value();
    }

    @Test
    void funnel_withReports_returnsShape() throws Exception {
        LocalDate to = LocalDate.now(AnalyticsDateSupport.VN);
        LocalDate from = to.minusDays(7);

        mockMvc.perform(get("/analytics/orders/funnel")
                        .param("fromDate", from.toString())
                        .param("toDate", to.toString())
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fromDate").value(from.toString()))
                .andExpect(jsonPath("$.toDate").value(to.toString()))
                .andExpect(jsonPath("$.totalOrders").exists())
                .andExpect(jsonPath("$.successRate").exists())
                .andExpect(jsonPath("$.cancelRate").exists())
                .andExpect(jsonPath("$.statusBuckets").isArray())
                .andExpect(jsonPath("$.statusBuckets.length()").value(4))
                .andExpect(jsonPath("$.funnelSteps").isArray())
                .andExpect(jsonPath("$.funnelSteps.length()").value(6))
                .andExpect(jsonPath("$.funnelSteps[0].step").value("created"))
                .andExpect(jsonPath("$.funnelSteps[5].step").value("completed"));
    }

    @Test
    void funnel_withoutReports_forbidden() throws Exception {
        LocalDate to = LocalDate.now(AnalyticsDateSupport.VN);
        mockMvc.perform(get("/analytics/orders/funnel")
                        .param("fromDate", to.toString())
                        .param("toDate", to.toString())
                        .header(HttpHeaders.AUTHORIZATION, bearer(salesToken)))
                .andExpect(status().isForbidden());
    }

    @Test
    void funnel_missingDates_badRequest() throws Exception {
        mockMvc.perform(get("/analytics/orders/funnel")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void cancellations_withReports_returnsShape() throws Exception {
        LocalDate to = LocalDate.now(AnalyticsDateSupport.VN);
        LocalDate from = to.minusDays(30);

        mockMvc.perform(get("/analytics/orders/cancellations")
                        .param("fromDate", from.toString())
                        .param("toDate", to.toString())
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fromDate").value(from.toString()))
                .andExpect(jsonPath("$.toDate").value(to.toString()))
                .andExpect(jsonPath("$.totalCancelled").exists())
                .andExpect(jsonPath("$.reasons").isArray());
    }

    @Test
    void cancellations_withoutReports_forbidden() throws Exception {
        LocalDate to = LocalDate.now(AnalyticsDateSupport.VN);
        mockMvc.perform(get("/analytics/orders/cancellations")
                        .param("fromDate", to.toString())
                        .param("toDate", to.toString())
                        .header(HttpHeaders.AUTHORIZATION, bearer(salesToken)))
                .andExpect(status().isForbidden());
    }

    @Test
    void cancellations_invertedRange_badRequest() throws Exception {
        mockMvc.perform(get("/analytics/orders/cancellations")
                        .param("fromDate", "2026-02-01")
                        .param("toDate", "2026-01-01")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isBadRequest());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
