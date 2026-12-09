package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.catalog.VolumeTier;
import com.hbsisms.feature.catalog.VolumeTierRepository;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.customer.pricing.PricingService;
import com.hbsisms.feature.customer.pricing.dto.PricedLineResponse;
import com.hbsisms.feature.customer.pricing.dto.PricingLineInput;
import com.hbsisms.feature.customer.pricing.dto.PricingRequest;
import com.hbsisms.feature.customer.pricing.dto.PricingResultResponse;
import com.hbsisms.feature.sales.dto.OrderDetailResponse;
import com.hbsisms.feature.sales.dto.QuoteConvertResponse;
import com.hbsisms.feature.sales.dto.QuoteDetailResponse;
import com.hbsisms.feature.sales.dto.QuoteInputRequest;
import com.hbsisms.feature.sales.dto.QuoteListItemResponse;
import com.hbsisms.feature.sales.dto.QuoteStatusRequest;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.CustomerRequestNotifier;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Báo giá: list / detail / create / status / convert → đơn.
 */
@Service
public class QuoteService {

    private static final Sort LIST_SORT = Sort.by(Sort.Direction.DESC, "createdAt");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private static final Map<QuoteStatus, List<QuoteStatus>> ALLOWED = new EnumMap<>(QuoteStatus.class);

    static {
        ALLOWED.put(QuoteStatus.DRAFT, List.of(QuoteStatus.SENT));
        ALLOWED.put(QuoteStatus.SENT, List.of(QuoteStatus.APPROVED, QuoteStatus.REJECTED));
    }

    private final QuoteRepository quoteRepository;
    private final SalesOrderRepository salesOrderRepository;
    private final SalesRequestRepository salesRequestRepository;
    private final CustomerRepository customerRepository;
    private final ProductVariantRepository productVariantRepository;
    private final VolumeTierRepository volumeTierRepository;
    private final UserRepository userRepository;
    private final PricingService pricingService;
    private final SalesOrderService salesOrderService;
    private final AuditLogService auditLogService;
    private final NotificationService notificationService;
    private final Clock clock;
    private CustomerRequestNotifier customerRequestNotifier;

    @Autowired
    void setCustomerRequestNotifier(CustomerRequestNotifier customerRequestNotifier) {
        this.customerRequestNotifier = customerRequestNotifier;
    }

    public QuoteService(
            QuoteRepository quoteRepository,
            SalesOrderRepository salesOrderRepository,
            SalesRequestRepository salesRequestRepository,
            CustomerRepository customerRepository,
            ProductVariantRepository productVariantRepository,
            VolumeTierRepository volumeTierRepository,
            UserRepository userRepository,
            PricingService pricingService,
            SalesOrderService salesOrderService,
            AuditLogService auditLogService,
            NotificationService notificationService,
            Clock clock) {
        this.quoteRepository = quoteRepository;
        this.salesOrderRepository = salesOrderRepository;
        this.salesRequestRepository = salesRequestRepository;
        this.customerRepository = customerRepository;
        this.productVariantRepository = productVariantRepository;
        this.volumeTierRepository = volumeTierRepository;
        this.userRepository = userRepository;
        this.pricingService = pricingService;
        this.salesOrderService = salesOrderService;
        this.auditLogService = auditLogService;
        this.notificationService = notificationService;
        this.clock = clock;
    }

    /** Writable: SENT quá hạn được ghi EXPIRED khi đọc (cùng hành vi mock FE). */
    @Transactional
    public PageResponse<QuoteListItemResponse> search(String q, String status, int page, int pageSize) {
        return PageResponse.from(quoteRepository
                .findAll(QuoteSpecifications.search(q, parseStatus(status)), PageRequests.of(page, pageSize, LIST_SORT))
                .map(quote -> {
                    expireIfNeeded(quote);
                    return QuoteListItemResponse.from(quote, convertedOrder(quote.getId()));
                }));
    }

    /** Writable: SENT quá hạn được ghi EXPIRED khi đọc (cùng hành vi mock FE). */
    @Transactional
    public QuoteDetailResponse get(Long id) {
        Quote quote = quoteRepository
                .findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy báo giá"));
        expireIfNeeded(quote);
        return QuoteDetailResponse.from(quote, convertedOrder(quote.getId()), this::tierDiscountPercent);
    }

    /** % giảm bậc khớp SL khay hiện tại (null nếu không phải TIER / hết bậc). */
    private BigDecimal tierDiscountPercent(QuoteLine line) {
        if (line.getPriceBasis() != PriceBasis.TIER || line.getVariant() == null) {
            return null;
        }
        List<VolumeTier> tiers = volumeTierRepository
                .findByVariant_IdAndMinQtyKhayLessThanEqualOrderByMinQtyKhayDesc(
                        line.getVariant().getId(), line.getQtyKhay());
        return tiers.isEmpty() ? null : tiers.get(0).getDiscountPercent();
    }

    @Transactional
    public QuoteDetailResponse create(QuoteInputRequest request, Long actorId) {
        Customer customer = customerRepository
                .findById(request.customerId())
                .orElseThrow(() -> ApiException.badRequest("Vui lòng chọn khách hàng"));
        if (!customer.isActive()) {
            throw ApiException.conflict("Khách hàng đã bị khóa, không thể lập báo giá");
        }
        if (request.lines() == null || request.lines().isEmpty()) {
            throw ApiException.badRequest("Báo giá phải có ít nhất một dòng hàng");
        }

        SalesRequest linkedRequest = null;
        if (request.requestId() != null) {
            linkedRequest = salesRequestRepository
                    .findById(request.requestId())
                    .orElseThrow(() -> ApiException.badRequest("Không tìm thấy yêu cầu"));
            if (linkedRequest.getCustomer() != null
                    && !linkedRequest.getCustomer().getId().equals(customer.getId())) {
                throw ApiException.badRequest("Khách hàng không khớp với yêu cầu");
            }
        }

        AppUser creator = actorId == null
                ? null
                : userRepository
                        .findById(actorId)
                        .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));

        PricingResultResponse priced = pricingService.resolve(new PricingRequest(
                customer.getId(),
                null,
                ZERO,
                ZERO,
                systemPricedLines(request.lines())));

        Quote quote = new Quote();
        quote.setCode(nextQuoteCode());
        quote.setCustomer(customer);
        quote.setRequest(linkedRequest);
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setSubtotal(priced.subtotal());
        quote.setTotal(priced.total());
        quote.setValidUntil(request.validUntil());
        quote.setCreatedBy(creator);
        quote.setNote(Strings.trimToNull(request.note()));

        for (PricedLineResponse line : priced.lines()) {
            ProductVariant variant = productVariantRepository
                    .findById(line.variantId())
                    .orElseThrow(() -> ApiException.badRequest("Quy cách không tồn tại"));
            QuoteLine row = new QuoteLine();
            row.setVariant(variant);
            row.setUnit(line.unit());
            row.setQty(line.qty());
            row.setQtyKhay(line.qtyKhay());
            row.setUnitPrice(line.unitPrice());
            row.setLineTotal(line.lineTotal());
            row.setPriceBasis(line.priceBasis());
            quote.addLine(row);
        }

        quoteRepository.save(quote);

        if (linkedRequest != null && linkedRequest.getStatus() == RequestStatus.NEW) {
            linkedRequest.setStatus(RequestStatus.QUOTING);
        }

        Map<String, Object> audit = new HashMap<>();
        audit.put("total", quote.getTotal());
        audit.put("requestId", request.requestId());
        auditLogService.record(actorId, "create", "quote", quote.getId(), audit);

        return get(quote.getId());
    }

    /** Chỉ sửa báo giá {@code DRAFT}: khách, hiệu lực, ghi chú, dòng hàng + giá. */
    @Transactional
    public QuoteDetailResponse update(Long id, QuoteInputRequest request, Long actorId) {
        Quote quote = quoteRepository
                .findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy báo giá"));
        if (quote.getStatus() != QuoteStatus.DRAFT) {
            throw ApiException.conflict("Chỉ sửa được báo giá đang nháp");
        }
        if (request.lines() == null || request.lines().isEmpty()) {
            throw ApiException.badRequest("Báo giá phải có ít nhất một dòng hàng");
        }

        Customer customer = customerRepository
                .findById(request.customerId())
                .orElseThrow(() -> ApiException.badRequest("Vui lòng chọn khách hàng"));
        if (!customer.isActive()) {
            throw ApiException.conflict("Khách hàng đã bị khóa, không thể lập báo giá");
        }

        SalesRequest linked = quote.getRequest();
        if (linked != null
                && linked.getCustomer() != null
                && !linked.getCustomer().getId().equals(customer.getId())) {
            throw ApiException.badRequest("Khách hàng không khớp với yêu cầu");
        }

        PricingResultResponse priced = pricingService.resolve(new PricingRequest(
                customer.getId(),
                null,
                ZERO,
                ZERO,
                systemPricedLines(request.lines())));

        quote.setCustomer(customer);
        quote.setValidUntil(request.validUntil());
        quote.setNote(Strings.trimToNull(request.note()));
        quote.setSubtotal(priced.subtotal());
        quote.setTotal(priced.total());

        List<QuoteLine> nextLines = new ArrayList<>();
        for (PricedLineResponse line : priced.lines()) {
            ProductVariant variant = productVariantRepository
                    .findById(line.variantId())
                    .orElseThrow(() -> ApiException.badRequest("Quy cách không tồn tại"));
            QuoteLine row = new QuoteLine();
            row.setVariant(variant);
            row.setUnit(line.unit());
            row.setQty(line.qty());
            row.setQtyKhay(line.qtyKhay());
            row.setUnitPrice(line.unitPrice());
            row.setLineTotal(line.lineTotal());
            row.setPriceBasis(line.priceBasis());
            nextLines.add(row);
        }
        quote.replaceLines(nextLines);

        Map<String, Object> audit = new HashMap<>();
        audit.put("total", quote.getTotal());
        auditLogService.record(actorId, "update", "quote", quote.getId(), audit);

        return get(quote.getId());
    }

    @Transactional
    public void setStatus(Long id, QuoteStatusRequest request, Long actorId) {
        Quote quote = quoteRepository
                .findWithHeaderById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy báo giá"));
        expireIfNeeded(quote);

        QuoteStatus next = request.status();
        List<QuoteStatus> allowed = ALLOWED.getOrDefault(quote.getStatus(), List.of());
        if (!allowed.contains(next)) {
            throw ApiException.conflict("Không thể chuyển sang trạng thái này");
        }

        quote.setStatus(next);
        if (next == QuoteStatus.APPROVED && actorId != null) {
            userRepository.findById(actorId).ifPresent(quote::setApprovedBy);
        }
        if (next == QuoteStatus.SENT) {
            notifyCustomerQuoteSent(quote);
        }

        Map<String, Object> audit = new HashMap<>();
        audit.put("status", next.code());
        auditLogService.record(actorId, "update", "quote", quote.getId(), audit);
    }

    /** Portal khách: chuông khi nhân viên bấm gửi báo giá (draft → sent). */
    private void notifyCustomerQuoteSent(Quote quote) {
        Customer customer = quote.getCustomer();
        if (customer == null) {
            return;
        }
        Customer withAccount = customerRepository.findWithAccountById(customer.getId()).orElse(customer);
        AppUser account = withAccount.getAccountUser();
        if (account == null || !account.isActive()) {
            return;
        }
        String quoteCode = quote.getCode() == null ? "" : quote.getCode();
        String total = quote.getTotal() == null ? "" : quote.getTotal().stripTrailingZeros().toPlainString();
        SalesRequest request = quote.getRequest();
        String link = request != null && request.getCode() != null
                ? "/yeu-cau/" + request.getCode()
                : "/don-hang";
        String body = request != null && request.getCode() != null
                ? "Báo giá " + quoteCode + " cho yêu cầu " + request.getCode()
                        + (total.isBlank() ? "" : " · tổng " + total + "đ")
                        + ". Xem chi tiết yêu cầu của bạn."
                : "Báo giá " + quoteCode
                        + (total.isBlank() ? "" : " · tổng " + total + "đ")
                        + " đã sẵn sàng.";
        notificationService.notifyUser(
                account,
                "quote-sent",
                "Bạn có báo giá mới",
                body,
                link);
    }

    @Transactional
    public QuoteConvertResponse convert(Long id, Long actorId) {
        OrderDetailResponse order = salesOrderService.createFromQuote(id, actorId);
        Map<String, Object> audit = new HashMap<>();
        audit.put("orderId", order.id());
        audit.put("orderCode", order.code());
        auditLogService.record(actorId, "convert", "quote", id, audit);
        return new QuoteConvertResponse(order.id(), order.code());
    }

    private SalesOrder convertedOrder(Long quoteId) {
        return salesOrderRepository.findFirstBySourceQuote_Id(quoteId).orElse(null);
    }

    private void expireIfNeeded(Quote quote) {
        if (quote.getStatus() != QuoteStatus.SENT) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        if (quote.getValidUntil() != null && quote.getValidUntil().isBefore(today)) {
            quote.setStatus(QuoteStatus.EXPIRED);
            notifyCustomerQuoteExpired(quote);
        }
    }

    private void notifyCustomerQuoteExpired(Quote quote) {
        String quoteCode = quote.getCode() == null ? "" : quote.getCode();
        SalesRequest request = quote.getRequest();
        String body = "Báo giá "
                + quoteCode
                + " đã hết hạn"
                + (request != null && request.getCode() != null ? " (yêu cầu " + request.getCode() + ")" : "")
                + ". Liên hệ cửa hàng nếu vẫn cần đặt hàng.";
        if (request != null && customerRequestNotifier != null) {
            customerRequestNotifier.notify(request, "quote-expired", "Báo giá đã hết hạn", body);
            return;
        }
        Customer customer = quote.getCustomer();
        if (customer == null) {
            return;
        }
        Customer withAccount = customerRepository.findWithAccountById(customer.getId()).orElse(customer);
        AppUser account = withAccount.getAccountUser();
        if (account == null || !account.isActive()) {
            return;
        }
        notificationService.notifyUser(account, "quote-expired", "Báo giá đã hết hạn", body, "/don-hang");
    }

    private String nextQuoteCode() {
        String year = LocalDate.now(clock).format(DateTimeFormatter.ofPattern("yyyy"));
        String prefix = "BG-" + year + "-";
        int next = quoteRepository.findCodesByPrefix(prefix).stream()
                .map(code -> code.substring(prefix.length()))
                .map(digits -> {
                    try {
                        return Integer.parseInt(digits);
                    } catch (NumberFormatException ex) {
                        return 0;
                    }
                })
                .max(Integer::compareTo)
                .orElse(0)
                + 1;
        return prefix + String.format(Locale.ROOT, "%04d", next);
    }

    private static QuoteStatus parseStatus(String raw) {
        try {
            return QuoteStatus.fromCode(Strings.trimToNull(raw));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    /** Báo giá không cho nhập tay — luôn resolve Niêm yết / Bậc / Giá riêng. */
    private static List<PricingLineInput> systemPricedLines(List<PricingLineInput> lines) {
        return lines.stream()
                .map((line) -> new PricingLineInput(line.variantId(), line.unit(), line.qty(), null))
                .toList();
    }
}
