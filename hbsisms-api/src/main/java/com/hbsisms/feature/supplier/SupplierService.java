package com.hbsisms.feature.supplier;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.supplier.dto.SupplierOptionResponse;
import com.hbsisms.feature.supplier.dto.SupplierRequest;
import com.hbsisms.feature.supplier.dto.SupplierResponse;
import com.hbsisms.feature.system.AuditLogService;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupplierService {

    public static final String REF_TYPE = "supplier";
    static final String CODE_PREFIX = "NCC-";

    /** Mã NCC sinh tăng dần theo id → xếp theo id = xếp theo mã. */
    private static final Sort CODE_ASC = Sort.by(Sort.Direction.ASC, "id");
    private static final Sort CODE_DESC = Sort.by(Sort.Direction.DESC, "id");
    private static final Pattern CODE_PATTERN = Pattern.compile("^NCC-(\\d+)$");
    /** Di động 10 số hoặc máy bàn 11 số, bắt đầu bằng 0. */
    private static final Pattern PHONE = Pattern.compile("^0\\d{9,10}$");
    private static final Pattern TAX_CODE = Pattern.compile("^\\d{10}(-\\d{3})?$");
    private static final Pattern EMAIL = Pattern.compile("^\\S+@\\S+\\.\\S+$");

    private final SupplierRepository supplierRepository;
    private final AuditLogService auditLogService;

    public SupplierService(SupplierRepository supplierRepository, AuditLogService auditLogService) {
        this.supplierRepository = supplierRepository;
        this.auditLogService = auditLogService;
    }

    /** "Đội tàu  Hòa Bình" → "doi-tau-hoa-binh": so trùng không phân biệt hoa thường, dấu, khoảng trắng. */
    public static String nameKey(String name) {
        return Strings.slugify(name);
    }

    /** @param sort "desc" = mã lớn nhất (mới thêm) trước; còn lại (mặc định) = NCC-001 trước */
    @Transactional(readOnly = true)
    public PageResponse<SupplierResponse> search(
            String q, String status, SupplierType type, GoodsGroup group, String sort, int page, int pageSize) {
        Boolean active = parseStatus(status);
        Sort listSort = "desc".equalsIgnoreCase(sort == null ? "" : sort.trim()) ? CODE_DESC : CODE_ASC;
        Page<Supplier> rows = supplierRepository.findAll(
                SupplierSpecifications.search(q, active, type, group), PageRequests.of(page, pageSize, listSort));
        Map<Long, Object[]> stats = statsFor(rows.getContent());
        return PageResponse.from(rows.map(s -> toResponse(s, stats.get(s.getId()))));
    }

    /** Toàn bộ nhà cung cấp cho ô chọn (không phân trang; danh mục nhỏ). */
    @Transactional(readOnly = true)
    public List<SupplierOptionResponse> options() {
        return supplierRepository.findAllByOrderByIdAsc().stream()
                .map(SupplierOptionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public SupplierResponse get(Long id) {
        Supplier supplier = require(id);
        return toResponse(supplier, statsFor(List.of(supplier)).get(id));
    }

    @Transactional
    public SupplierResponse create(SupplierRequest request, Long actorId) {
        Supplier supplier = new Supplier();
        apply(supplier, request);
        if (supplierRepository.existsByNameKey(supplier.getNameKey())) {
            throw duplicateName(supplier.getName());
        }
        supplier.setCode(nextCode(supplierRepository.findAllCodes()));
        supplierRepository.save(supplier);
        audit(actorId, "create", supplier);
        return toResponse(supplier, null);
    }

    @Transactional
    public SupplierResponse update(Long id, SupplierRequest request, Long actorId) {
        Supplier supplier = require(id);
        boolean wasActive = supplier.isActive();
        apply(supplier, request);
        if (supplierRepository.existsByNameKeyAndIdNot(supplier.getNameKey(), id)) {
            throw duplicateName(supplier.getName());
        }
        supplierRepository.save(supplier);
        Map<String, Object> extra = new HashMap<>();
        if (wasActive != supplier.isActive()) {
            extra.put("isActive", supplier.isActive());
        }
        audit(actorId, "update", supplier, extra);
        return toResponse(supplier, statsFor(List.of(supplier)).get(id));
    }

    /**
     * Xóa hẳn nhà cung cấp nhập nhầm / thêm thử. Chỉ được khi chưa có phiếu nhập nào (kể cả đã hủy);
     * đã có giao dịch thì chuyển "Ngừng hợp tác" để giữ lịch sử.
     */
    @Transactional
    public void delete(Long id, Long actorId) {
        Supplier supplier = require(id);
        long receipts = supplierRepository.countAllReceipts(id);
        if (receipts > 0) {
            throw ApiException.conflict("Không xóa được " + supplier.getName() + " vì đã có " + receipts
                    + " phiếu nhập. Hãy chuyển sang “Ngừng hợp tác” để giữ lịch sử.");
        }
        supplierRepository.delete(supplier);
        audit(actorId, "delete", supplier);
    }

    /** Dùng cho phiếu nhập: nhà cung cấp phải tồn tại và đang hợp tác. */
    @Transactional(readOnly = true)
    public Supplier requireActive(Long id) {
        if (id == null) {
            throw ApiException.badRequest("Vui lòng chọn nhà cung cấp");
        }
        Supplier supplier = require(id);
        if (!supplier.isActive()) {
            throw ApiException.badRequest("Nhà cung cấp " + supplier.getName() + " đã ngừng hợp tác, vui lòng chọn nơi khác");
        }
        return supplier;
    }

    static String nextCode(List<String> existingCodes) {
        int max = 0;
        for (String code : existingCodes) {
            if (code == null) {
                continue;
            }
            Matcher m = CODE_PATTERN.matcher(code);
            if (m.matches()) {
                max = Math.max(max, Integer.parseInt(m.group(1)));
            }
        }
        return CODE_PREFIX + String.format("%03d", max + 1);
    }

    private Supplier require(Long id) {
        return supplierRepository.findById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy nhà cung cấp"));
    }

    private static void apply(Supplier supplier, SupplierRequest request) {
        String name = Strings.trimToNull(request.name());
        if (name == null) {
            throw ApiException.badRequest("Vui lòng nhập tên nhà cung cấp");
        }
        name = name.replaceAll("\\s+", " ");
        String key = nameKey(name);
        if (key == null) {
            throw ApiException.badRequest("Tên nhà cung cấp phải có chữ hoặc số");
        }
        supplier.setName(name);
        supplier.setNameKey(key);
        supplier.setSupplierType(request.supplierType() == null ? SupplierType.OTHER : request.supplierType());
        supplier.setContactName(Strings.trimToNull(request.contactName()));
        supplier.setPhone(normalizePhone(request.phone()));
        supplier.setEmail(normalizeEmail(request.email()));
        supplier.setTaxCode(normalizeTaxCode(request.taxCode()));
        supplier.setAddress(Strings.trimToNull(request.address()));
        supplier.setNote(Strings.trimToNull(request.note()));
        supplier.setActive(request.isActive() == null || request.isActive());
        EnumSet<GoodsGroup> groups = EnumSet.noneOf(GoodsGroup.class);
        if (request.goodsGroups() != null) {
            request.goodsGroups().stream().filter(java.util.Objects::nonNull).forEach(groups::add);
        }
        supplier.setGoodsGroups(groups);
    }

    static String normalizePhone(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        String digits = value.replaceAll("[\\s.()-]", "");
        if (digits.startsWith("+84")) {
            digits = "0" + digits.substring(3);
        }
        if (!PHONE.matcher(digits).matches()) {
            throw ApiException.badRequest("Số điện thoại không hợp lệ (10 hoặc 11 số, bắt đầu bằng 0)");
        }
        return digits;
    }

    private static String normalizeEmail(String raw) {
        String value = Strings.trimToNull(raw);
        if (value != null && !EMAIL.matcher(value).matches()) {
            throw ApiException.badRequest("Email không hợp lệ");
        }
        return value;
    }

    private static String normalizeTaxCode(String raw) {
        String value = Strings.trimToNull(raw);
        if (value != null && !TAX_CODE.matcher(value).matches()) {
            throw ApiException.badRequest("Mã số thuế gồm 10 số, hoặc 10 số kèm đuôi -xxx");
        }
        return value;
    }

    private static Boolean parseStatus(String status) {
        String value = Strings.trimToNull(status);
        if (value == null) {
            return null;
        }
        return switch (value.toLowerCase()) {
            case "active" -> true;
            case "inactive" -> false;
            default -> throw ApiException.badRequest("Trạng thái lọc không hợp lệ");
        };
    }

    private static ApiException duplicateName(String name) {
        return ApiException.conflict("Đã có nhà cung cấp tên \"" + name + "\" (hoặc tên giống vậy khi bỏ dấu)");
    }

    private Map<Long, Object[]> statsFor(List<Supplier> suppliers) {
        Map<Long, Object[]> out = new HashMap<>();
        if (suppliers.isEmpty()) {
            return out;
        }
        List<Long> ids = suppliers.stream().map(Supplier::getId).toList();
        for (Object[] row : supplierRepository.receiptStats(ids)) {
            out.put((Long) row[0], row);
        }
        // Thêm cờ "đã có phiếu nào chưa" (kể cả phiếu đã hủy) để biết NCC nào được xóa.
        for (Long id : supplierRepository.idsWithReceipts(ids)) {
            Object[] row = out.get(id);
            out.put(id, new Object[] {id, row == null ? 0L : row[1], row == null ? null : row[2], Boolean.TRUE});
        }
        return out;
    }

    private static SupplierResponse toResponse(Supplier supplier, Object[] stats) {
        long count = stats == null ? 0 : ((Number) stats[1]).longValue();
        Instant last = stats == null ? null : (Instant) stats[2];
        boolean hasAny = stats != null && stats.length > 3 ? Boolean.TRUE.equals(stats[3]) : count > 0;
        return SupplierResponse.from(supplier, count, last, hasAny ? Math.max(count, 1) : 0);
    }

    private void audit(Long actorId, String action, Supplier supplier) {
        audit(actorId, action, supplier, Map.of());
    }

    private void audit(Long actorId, String action, Supplier supplier, Map<String, Object> extra) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", supplier.getCode());
        detail.put("name", supplier.getName());
        detail.putAll(extra);
        auditLogService.record(actorId, action, REF_TYPE, supplier.getId(), detail);
    }
}
