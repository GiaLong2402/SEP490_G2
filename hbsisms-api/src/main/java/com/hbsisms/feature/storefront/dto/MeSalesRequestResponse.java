package com.hbsisms.feature.storefront.dto;

import com.hbsisms.feature.sales.Quote;
import com.hbsisms.feature.sales.SalesRequest;
import com.hbsisms.feature.sales.dto.SalesRequestLineResponse;
import com.hbsisms.feature.sales.dto.SalesRequestResponse;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Portal {@code /me/sales-requests} shape — {@code status} UPPERCASE for external FE
 * (staff {@code SalesRequestResponse} keeps lowercase {@code @JsonValue}).
 */
public record MeSalesRequestResponse(
        Long id,
        String code,
        String summary,
        String status,
        Instant receivedAt,
        LocalDate neededDate,
        Integer requestedQty,
        Integer availableQty,
        Boolean feasible,
        Integer fulfillableQty,
        Integer shortageQty,
        LocalDate expectedDate,
        String rejectReason,
        String note,
        String orderCode,
        String contactPhone,
        String contactAddress,
        Long shipAddressId,
        ShippingQuoteResponse shipping,
        List<SalesRequestLineResponse> lines,
        MeQuoteSummaryResponse quote) {

    public static MeSalesRequestResponse from(SalesRequest request) {
        return from(request, null, mapLines(request), null);
    }

    public static MeSalesRequestResponse from(SalesRequest request, Quote quote) {
        return from(request, quote, mapLines(request), null);
    }

    public static MeSalesRequestResponse from(
            SalesRequest request, Quote quote, List<SalesRequestLineResponse> lines) {
        return from(request, quote, lines, null);
    }

    /** List portal — truyền {@code lines} rỗng để tránh N+1; detail có thể kèm {@code shipping}. */
    public static MeSalesRequestResponse from(
            SalesRequest request,
            Quote quote,
            List<SalesRequestLineResponse> lines,
            ShippingQuoteResponse shipping) {
        String phone = request.getContactPhone();
        if ((phone == null || phone.isBlank()) && request.getCustomer() != null) {
            phone = request.getCustomer().getPhone();
        }
        return new MeSalesRequestResponse(
                request.getId(),
                request.getCode(),
                request.getSummary() == null ? "" : request.getSummary(),
                request.getStatus() == null ? null : request.getStatus().name(),
                request.getReceivedAt(),
                request.getNeededDate(),
                request.getRequestedQty(),
                request.getAvailableQty(),
                request.getFeasible(),
                request.getFulfillableQty(),
                request.getShortageQty(),
                request.getExpectedDate(),
                request.getRejectReason() == null ? "" : request.getRejectReason(),
                request.getNote() == null ? "" : request.getNote(),
                request.getOrderCode(),
                phone,
                request.getContactAddress(),
                request.getShipAddressId(),
                shipping,
                lines == null ? List.of() : lines,
                quote == null ? null : MeQuoteSummaryResponse.from(quote));
    }

    public static MeSalesRequestResponse from(SalesRequestResponse staff) {
        return new MeSalesRequestResponse(
                staff.id(),
                staff.code(),
                staff.summary() == null ? "" : staff.summary(),
                staff.status() == null ? null : staff.status().name(),
                staff.receivedAt(),
                staff.neededDate(),
                staff.requestedQty(),
                staff.availableQty(),
                staff.feasible(),
                staff.fulfillableQty(),
                staff.shortageQty(),
                staff.expectedDate(),
                staff.rejectReason() == null ? "" : staff.rejectReason(),
                staff.note() == null ? "" : staff.note(),
                staff.orderCode(),
                staff.contactPhone(),
                staff.contactAddress(),
                staff.shipAddressId(),
                staff.shipping(),
                staff.lines() == null ? List.of() : staff.lines(),
                null);
    }

    private static List<SalesRequestLineResponse> mapLines(SalesRequest request) {
        return request.getLines().stream().map(SalesRequestLineResponse::from).toList();
    }
}
