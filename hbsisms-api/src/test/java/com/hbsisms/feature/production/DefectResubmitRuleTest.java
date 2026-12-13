package com.hbsisms.feature.production;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.production.dto.FinishedPackInput;
import com.hbsisms.feature.production.dto.ProductionOrderCompleteRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class DefectResubmitRuleTest {

    private static final ProductionOrderCompleteRequest SENT = request("45", "5", "Hỏng", "a", "b");

    @Test
    void unchanged_isRefused_whateverTheReason() {
        refused("Khác hẳn", request("45.000", "5.0", " hỏng. ", "b", "a"), "Chưa có thay đổi");
        refused("Vẫn đóng gói lại được", SENT, "Chưa có thay đổi");
    }

    @Test
    void otherReasons_acceptAnyChange() {
        accepted("Tỷ lệ hỏng bất thường: 10%", request("46", "4", "Hỏng", "a", "b"));
        accepted("Đếm lại", request("45", "5", "Rơi vỡ khay", "a", "b"));
        accepted("Đếm lại", request("45", "5", "Hỏng", "a"));
    }

    @Test
    void photoReason_needsANewPhoto() {
        refused(DefectResubmitRule.PHOTO, request("45", "5", "Hỏng", "a"), "1 ảnh mới");
        refused(DefectResubmitRule.PHOTO + ": chụp lại", request("46", "4", "Hỏng", "a", "b"), "1 ảnh mới");
        accepted(DefectResubmitRule.PHOTO, request("45", "5", "Hỏng", "c"));
    }

    @Test
    void quantityReason_needsNewQuantityOrPhoto() {
        refused(DefectResubmitRule.QUANTITY, request("45", "5", "Rơi vỡ khay", "a", "b"), "số khay");
        accepted(DefectResubmitRule.QUANTITY, request("48", "2", "Hỏng", "a", "b"));
        accepted(DefectResubmitRule.QUANTITY, request("45", "5", "Hỏng", "a", "b", "c"));
    }

    @Test
    void vagueReason_needsASpecificReason() {
        refused(DefectResubmitRule.VAGUE_REASON, request("46", "4", "Hỏng", "a", "b"), "lý do hỏng");
        refused(DefectResubmitRule.VAGUE_REASON, request("45", "5", "Bị  hư!", "a", "b"), "lý do hỏng");
        accepted(DefectResubmitRule.VAGUE_REASON, request("45", "5", "Rách màng bọc", "a", "b"));
    }

    @Test
    void quickReason_needsANote() {
        assertThat(DefectResubmitRule.missingNote(DefectResubmitRule.PHOTO)).isTrue();
        assertThat(DefectResubmitRule.missingNote("Vẫn đóng gói lại được:  ")).isTrue();
        assertThat(DefectResubmitRule.missingNote(DefectResubmitRule.PHOTO + ": chụp lại gần hơn")).isFalse();
        assertThat(DefectResubmitRule.missingNote("Đếm lại giúp anh")).isFalse();
    }

    private static void refused(String reason, ProductionOrderCompleteRequest now, String message) {
        assertThatThrownBy(() -> DefectResubmitRule.check(reason, SENT, now))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining(message);
    }

    private static void accepted(String reason, ProductionOrderCompleteRequest now) {
        assertThatCode(() -> DefectResubmitRule.check(reason, SENT, now)).doesNotThrowAnyException();
    }

    private static ProductionOrderCompleteRequest request(String ok, String bad, String reason, String... photos) {
        return new ProductionOrderCompleteRequest(
                new BigDecimal(ok), null, null, LocalDate.of(2026, 12, 13), new BigDecimal(bad), reason,
                List.of(photos), List.of(), List.of(new FinishedPackInput(33L, new BigDecimal(ok))));
    }
}
