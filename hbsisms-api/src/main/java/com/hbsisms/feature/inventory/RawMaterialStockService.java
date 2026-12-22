package com.hbsisms.feature.inventory;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.costing.CostItemType;
import com.hbsisms.feature.costing.CostRunningWacService;
import com.hbsisms.feature.costing.CostingMovementService;
import com.hbsisms.feature.costing.CostingService;
import com.hbsisms.feature.user.AppUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Một chỗ duy nhất thay đổi tồn nguyên vật liệu theo lô (Inter 1 dòng 47): tạo lô, cộng {@code qtyOnHand}
 * và ghi sổ kho NVL trong cùng transaction. Luôn giữ tổng {@code qtyRemaining} các lô = {@code qtyOnHand}.
 * Xuất NVL cho xưởng: <strong>FEFO</strong> chọn lô (HSD gần trước); định giá IssueSlice / sổ xuất theo
 * <strong>WAC liên hoàn</strong> {@code (GT tồn trước + GT nhập) / (SL tồn trước + SL nhập)} trên số dư chạy
 * (mirror kỳ OPEN nếu có)
 * (fallback giá lô nếu chưa có ĐG).
 */
@Service
public class RawMaterialStockService {

    private static final Logger log = LoggerFactory.getLogger(RawMaterialStockService.class);

    /** refType trên sổ kho NVL cho lô tồn đầu kỳ (tồn có từ trước khi quản lý theo lô). */
    public static final String REF_OPENING = "opening_balance";

    /** refType xuất NVL cho lệnh sản xuất (phiếu xuất). */
    public static final String REF_MATERIAL_ISSUE = "material_issue";

    /** refType trả NVL dư về lô gốc sau sản xuất (refId = id lệnh). */
    public static final String REF_PRODUCTION_ORDER = "production_order";

    /** refType bỏ lô (refId = id lô). */
    public static final String REF_LOT_DISCARD = "raw_lot_discard";

    /** refType bỏ phần thập phân tồn đếm cái (túi/cái…) — dữ liệu cũ từ % hao BOM. */
    public static final String REF_PIECE_FRACTION = "piece_fraction_scrap";

    static final String COLD_ZONE_PREFIX = "LANH";

    static final String OPENING_LOT_CODE = "TON-DAU";

    /** Một lát xuất từ đúng một lô (task 50). */
    public record IssueSlice(RawMaterialLot lot, BigDecimal qty, BigDecimal unitCost) {}

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter LOT_DAY = DateTimeFormatter.ofPattern("yyMMdd");
    private static final int MAX_LOTS_PER_DAY = 999;

    private final RawMaterialRepository rawMaterialRepository;
    private final RawMaterialLotRepository rawMaterialLotRepository;
    private final RawMaterialLedgerRepository rawMaterialLedgerRepository;
    private final CostingMovementService costingMovementService;
    private final CostingService costingService;
    private final CostRunningWacService runningWacService;
    private final RawLowStockNotifier rawLowStockNotifier;
    private final Clock clock;

    public RawMaterialStockService(
            RawMaterialRepository rawMaterialRepository,
            RawMaterialLotRepository rawMaterialLotRepository,
            RawMaterialLedgerRepository rawMaterialLedgerRepository,
            CostingMovementService costingMovementService,
            CostingService costingService,
            CostRunningWacService runningWacService,
            RawLowStockNotifier rawLowStockNotifier,
            Clock clock) {
        this.rawMaterialRepository = rawMaterialRepository;
        this.rawMaterialLotRepository = rawMaterialLotRepository;
        this.rawMaterialLedgerRepository = rawMaterialLedgerRepository;
        this.costingMovementService = costingMovementService;
        this.costingService = costingService;
        this.runningWacService = runningWacService;
        this.rawLowStockNotifier = rawLowStockNotifier;
        this.clock = clock;
    }

    /**
     * Nhập một lô NVL. {@code material} phải đã được khóa ({@link RawMaterialRepository#findByIdForUpdate}).
     *
     * @param lotCode trống → tự sinh {@code NVL-yyMMdd-NN} (duy nhất trong NVL đó)
     * @return lô vừa tạo
     */
    @Transactional
    public RawMaterialLot receive(
            RawMaterial material,
            String lotCode,
            LocalDate mfgDate,
            LocalDate expDate,
            BigDecimal unitPrice,
            BigDecimal qty,
            GoodsReceipt receipt,
            AppUser actor,
            String note) {
        if (qty == null || qty.signum() <= 0) {
            throw ApiException.badRequest("Số lượng nhập phải lớn hơn 0");
        }
        RawQuantityRules.requireWholeIfPiece(material.getUnit(), qty, material.getName());
        String code = Strings.trimToNull(lotCode);
        if (code == null) {
            code = autoLotCode(material);
        } else if (rawMaterialLotRepository.existsByRawMaterial_IdAndLotCodeIgnoreCase(material.getId(), code)) {
            throw ApiException.conflict("Mã lô " + code + " đã có cho nguyên liệu " + material.getName());
        }

        Instant now = Instant.now(clock);
        RawMaterialLot lot = new RawMaterialLot();
        lot.setRawMaterial(material);
        lot.setLotCode(code);
        lot.setMfgDate(mfgDate);
        lot.setExpDate(expDate);
        lot.setUnitPrice(unitPrice);
        lot.setQtyReceived(qty);
        lot.setQtyRemaining(qty);
        lot.setReceipt(receipt);
        lot.setReceivedAt(now);
        lot = rawMaterialLotRepository.saveAndFlush(lot);

        BigDecimal balance = material.getQtyOnHand().add(qty);
        material.setQtyOnHand(balance);
        rawMaterialRepository.save(material);

        RawMaterialLedger entry = new RawMaterialLedger();
        entry.setRawMaterial(material);
        entry.setLot(lot);
        entry.setEntryType(RawLedgerEntryType.IN);
        entry.setQtyDelta(qty);
        entry.setBalanceAfter(balance);
        entry.setUnitPrice(unitPrice);
        entry.setRefType(receipt == null ? null : GoodsReceiptService.REF_TYPE);
        entry.setRefId(receipt == null ? null : receipt.getId());
        entry.setNote(note);
        entry.setCreatedBy(actor);
        entry.setCreatedAt(now);
        rawMaterialLedgerRepository.save(entry);
        costingMovementService.recordInbound(
                CostItemType.RAW_MATERIAL,
                material.getId(),
                qty,
                unitPrice,
                receipt == null ? null : GoodsReceiptService.REF_TYPE,
                receipt == null ? null : receipt.getId());
        return lot;
    }

    /**
     * Khu lạnh của kho nguyên liệu = khu có mã bắt đầu bằng {@code LANH} (LANH, LANH-2…). Đồ khu lạnh dư sau sản xuất
     * tách thành lô -TL hạn ngắn; đồ khu khác trả thẳng về lô đã xuất.
     */
    public static boolean isColdStorage(RawMaterial material) {
        Location zone = material == null ? null : material.getStorageLocation();
        String code = zone == null || zone.getCode() == null ? "" : zone.getCode().trim().toUpperCase(Locale.ROOT);
        return code.startsWith(COLD_ZONE_PREFIX);
    }

    /**
     * Cộng lại phần dư vào chính lô đã xuất (đồ khu khô): giữ mã lô, HSD, đơn giá vật lý;
     * WAC inbound dùng giá lô (fallback). Prefer
     * {@link #returnToLot(Long, BigDecimal, BigDecimal, String, Long, AppUser, String)} khi trả dư SX
     * để khớp ĐG xuất (WAC).
     */
    @Transactional
    public RawMaterialLot returnToLot(Long lotId, BigDecimal qty, String refType, Long refId, AppUser actor, String note) {
        return returnToLot(lotId, qty, null, refType, refId, actor, note);
    }

    /**
     * Như {@link #returnToLot(Long, BigDecimal, String, Long, AppUser, String)} nhưng WAC inbound theo
     * {@code inboundUnitCost} (null → giá lô). Dùng khi trả NVL dư lệnh SX đúng ĐG lúc xuất.
     */
    @Transactional
    public RawMaterialLot returnToLot(
            Long lotId,
            BigDecimal qty,
            BigDecimal inboundUnitCost,
            String refType,
            Long refId,
            AppUser actor,
            String note) {
        if (qty == null || qty.signum() <= 0) {
            throw ApiException.badRequest("Số lượng trả lại phải lớn hơn 0");
        }
        RawMaterialLot lot = rawMaterialLotRepository
                .findByIdForUpdate(lotId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lô nguyên liệu"));
        RawMaterial material = rawMaterialRepository
                .findByIdForUpdate(lot.getRawMaterial().getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"));
        RawQuantityRules.requireWholeIfPiece(material.getUnit(), qty, material.getName());
        Instant now = Instant.now(clock);
        lot.setQtyRemaining(lot.getQtyRemaining().add(qty));
        rawMaterialLotRepository.save(lot);

        BigDecimal balance = material.getQtyOnHand().add(qty);
        material.setQtyOnHand(balance);
        rawMaterialRepository.save(material);

        writeLedger(material, lot, RawLedgerEntryType.IN, qty, balance, refType, refId, actor, note, now);
        BigDecimal wacUnit =
                inboundUnitCost != null
                        ? inboundUnitCost
                        : (lot.getUnitPrice() == null ? BigDecimal.ZERO : lot.getUnitPrice());
        costingMovementService.recordInbound(
                CostItemType.RAW_MATERIAL, material.getId(), qty, wacUnit, refType, refId);
        return lot;
    }

    /**
     * Dòng 54 — bỏ phần còn lại của lô (hết hạn / hư hỏng / khác): số còn về 0, trừ tồn NVL, ghi sổ DISCARD.
     * Kiểm soát duyệt nằm ở {@link RawLotDiscardService}; hàm này chỉ thực hiện.
     */
    @Transactional
    public RawMaterialLot discard(Long lotId, String reasonCode, String note, AppUser actor) {
        return discard(lotId, reasonCode, note, null, actor);
    }

    /**
     * Như {@link #discard(Long, String, String, AppUser)} nhưng bỏ một phần: lô còn hạn bỏ {@code requestedQty};
     * lô đã hết hạn (hoặc {@code requestedQty} trống) luôn bỏ hết phần còn lại.
     */
    @Transactional
    public RawMaterialLot discard(Long lotId, String reasonCode, String note, BigDecimal requestedQty, AppUser actor) {
        RawLotDiscardReason reason = parseDiscardReason(reasonCode, note);
        String cleanNote = Strings.trimToNull(note);
        RawMaterialLot lot = rawMaterialLotRepository
                .findByIdForUpdate(lotId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lô nguyên liệu"));
        LocalDate today = LocalDate.now(clock.withZone(VN));
        BigDecimal qty = discardQty(lot, reason, requestedQty, today);
        RawMaterial material = rawMaterialRepository
                .findByIdForUpdate(lot.getRawMaterial().getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"));

        Instant now = Instant.now(clock);
        lot.setQtyRemaining(lot.getQtyRemaining().subtract(qty).max(BigDecimal.ZERO));
        rawMaterialLotRepository.save(lot);

        BigDecimal before = material.getQtyOnHand();
        BigDecimal balance = before.subtract(qty).max(BigDecimal.ZERO);
        material.setQtyOnHand(balance);
        rawMaterialRepository.save(material);

        String ledgerNote = "Bỏ lô " + lot.getLotCode() + " · " + reason.label() + (cleanNote == null ? "" : " · " + cleanNote);
        writeLedger(material, lot, RawLedgerEntryType.DISCARD, qty.negate(), balance, REF_LOT_DISCARD, lot.getId(), actor, ledgerNote, now);
        // BQ chỉ gồm lô còn hạn: lô hết hạn không trừ sổ vốn lần nữa; lô còn hạn thì OUT rồi căn lại.
        boolean usableForWac = lot.getExpDate() == null || !lot.getExpDate().isBefore(today);
        if (usableForWac) {
            costingMovementService.recordOutbound(
                    CostItemType.RAW_MATERIAL, material.getId(), qty, REF_LOT_DISCARD, lot.getId());
        }
        runningWacService.resyncRawMaterialFromLots(material.getId());
        rawLowStockNotifier.stockDecreased(material, before, actor);
        log.info("Discarded raw lot {} qty={} reason={}", lot.getLotCode(), qty, reason);
        // open-in-view=false: hydrate LAZY receipt trước khi controller map RawMaterialLotResponse.
        GoodsReceipt receipt = lot.getReceipt();
        if (receipt != null) {
            receipt.getCode();
        }
        return lot;
    }

    static RawLotDiscardReason parseDiscardReason(String reasonCode, String note) {
        RawLotDiscardReason reason;
        try {
            reason = RawLotDiscardReason.fromCode(reasonCode);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
        if (reason == RawLotDiscardReason.OTHER && Strings.trimToNull(note) == null) {
            throw ApiException.badRequest("Ghi rõ lý do khi chọn \"Khác\"");
        }
        return reason;
    }

    static boolean isLotExpired(RawMaterialLot lot, LocalDate today) {
        return lot.getExpDate() != null && lot.getExpDate().isBefore(today);
    }

    /** Số lượng sẽ bỏ: lô hết hạn → toàn bộ phần còn; lô còn hạn → {@code requestedQty} (0 &lt; qty ≤ còn). */
    static BigDecimal discardQty(
            RawMaterialLot lot, RawLotDiscardReason reason, BigDecimal requestedQty, LocalDate today) {
        BigDecimal remaining = lot.getQtyRemaining();
        if (remaining == null || remaining.signum() <= 0) {
            throw ApiException.conflict("Lô " + lot.getLotCode() + " đã hết, không còn gì để bỏ");
        }
        boolean expired = isLotExpired(lot, today);
        if (reason == RawLotDiscardReason.EXPIRED && !expired) {
            throw ApiException.badRequest("Lô " + lot.getLotCode() + " chưa hết hạn, chọn Hư hỏng hoặc Khác");
        }
        if (expired || requestedQty == null) {
            return remaining;
        }
        if (requestedQty.signum() <= 0) {
            throw ApiException.badRequest("Số lượng bỏ phải lớn hơn 0");
        }
        if (requestedQty.compareTo(remaining) > 0) {
            throw ApiException.conflict("Lô " + lot.getLotCode() + " chỉ còn " + remaining.stripTrailingZeros().toPlainString()
                    + ", không bỏ quá số còn");
        }
        RawMaterial material = lot.getRawMaterial();
        RawQuantityRules.requireWholeIfPiece(material.getUnit(), requestedQty, material.getName());
        return requestedQty;
    }

    private void writeLedger(
            RawMaterial material,
            RawMaterialLot lot,
            RawLedgerEntryType type,
            BigDecimal qtyDelta,
            BigDecimal balance,
            String refType,
            Long refId,
            AppUser actor,
            String note,
            Instant at) {
        RawMaterialLedger entry = new RawMaterialLedger();
        entry.setRawMaterial(material);
        entry.setLot(lot);
        entry.setEntryType(type);
        entry.setQtyDelta(qtyDelta);
        entry.setBalanceAfter(balance);
        entry.setUnitPrice(lot.getUnitPrice() == null ? BigDecimal.ZERO : lot.getUnitPrice());
        entry.setRefType(refType);
        entry.setRefId(refId);
        entry.setNote(note);
        entry.setCreatedBy(actor);
        entry.setCreatedAt(at);
        rawMaterialLedgerRepository.save(entry);
    }

    /** Lô của NVL theo thứ tự FEFO; {@code availableOnly} = chỉ lô còn tồn. */
    @Transactional(readOnly = true)
    public List<RawMaterialLot> lots(Long rawMaterialId, boolean availableOnly) {
        if (!rawMaterialRepository.existsById(rawMaterialId)) {
            throw ApiException.notFound("Không tìm thấy nguyên liệu");
        }
        return rawMaterialLotRepository.findFefo(rawMaterialId, availableOnly);
    }

    /** Các lô sinh ra từ một phiếu nhập. */
    public List<RawMaterialLot> lotsOfReceipt(Long receiptId) {
        return rawMaterialLotRepository.findByReceipt_IdOrderByIdAsc(receiptId);
    }

    /**
     * Xuất đúng một lô. {@code material} phải đã khóa {@code findByIdForUpdate}.
     * Lô được khóa lại trong method.
     */
    @Transactional
    public IssueSlice issueFromLot(
            RawMaterial material,
            Long lotId,
            BigDecimal qty,
            String refType,
            Long refId,
            AppUser actor,
            String note) {
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(material.getId(), "material id");
        if (qty == null || qty.signum() <= 0) {
            throw ApiException.badRequest("Số lượng xuất phải lớn hơn 0");
        }
        RawQuantityRules.requireWholeIfPiece(material.getUnit(), qty, material.getName());
        RawMaterialLot lot = rawMaterialLotRepository
                .findByIdForUpdate(lotId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lô nguyên liệu"));
        if (!lot.getRawMaterial().getId().equals(material.getId())) {
            throw ApiException.badRequest("Lô không thuộc nguyên liệu " + material.getName());
        }
        if (lot.getQtyRemaining().compareTo(qty) < 0) {
            throw ApiException.conflict(
                    "Lô " + lot.getLotCode() + " không đủ tồn (còn " + lot.getQtyRemaining() + ")");
        }
        Instant now = Instant.now(clock);
        lot.setQtyRemaining(lot.getQtyRemaining().subtract(qty));
        rawMaterialLotRepository.save(lot);

        BigDecimal balance = material.getQtyOnHand().subtract(qty);
        if (balance.signum() < 0) {
            throw ApiException.conflict("Không đủ tồn nguyên liệu " + material.getName());
        }
        material.setQtyOnHand(balance);
        rawMaterialRepository.save(material);

        // FEFO đã chọn lô; tiền xuất SX / IssueSlice = WAC liên hoàn NVL (fallback giá lô).
        BigDecimal lotPrice = lot.getUnitPrice() == null ? BigDecimal.ZERO : lot.getUnitPrice();
        BigDecimal unitCost = costingService.resolveRawIssueUnitCost(material.getId(), lotPrice);
        RawMaterialLedger entry = new RawMaterialLedger();
        entry.setRawMaterial(material);
        entry.setLot(lot);
        entry.setEntryType(RawLedgerEntryType.OUT);
        entry.setQtyDelta(qty.negate());
        entry.setBalanceAfter(balance);
        entry.setUnitPrice(unitCost);
        entry.setRefType(refType);
        entry.setRefId(refId);
        entry.setNote(note);
        entry.setCreatedBy(actor);
        entry.setCreatedAt(now);
        rawMaterialLedgerRepository.save(entry);
        // Task 56 — xuất ghi giá tạm WAC trên sổ kỳ.
        costingMovementService.recordOutbound(
                CostItemType.RAW_MATERIAL, material.getId(), qty, refType, refId);
        return new IssueSlice(lot, qty, unitCost);
    }

    /**
     * Xuất theo FEFO đủ {@code qty}, bỏ qua lô đã hết hạn. {@code material} phải đã khóa.
     *
     * @return các lát (một phần tử / lô)
     */
    @Transactional
    public List<IssueSlice> issueFefo(
            RawMaterial material,
            BigDecimal qty,
            String refType,
            Long refId,
            AppUser actor,
            String note) {
        Objects.requireNonNull(material, "material");
        if (qty == null || qty.signum() <= 0) {
            throw ApiException.badRequest("Số lượng xuất phải lớn hơn 0");
        }
        RawQuantityRules.requireWholeIfPiece(material.getUnit(), qty, material.getName());
        LocalDate today = LocalDate.now(clock.withZone(VN));
        BigDecimal usable = rawMaterialLotRepository.sumUsableRemaining(material.getId(), today);
        if (usable == null) {
            usable = BigDecimal.ZERO;
        }
        if (RawQuantityRules.isPieceUnit(material.getUnit())) {
            usable = RawQuantityRules.wholeUsable(usable);
        }
        if (usable.compareTo(qty) < 0) {
            throw ApiException.conflict(
                    "Không đủ tồn nguyên liệu dùng được " + material.getName()
                            + " (còn " + usable + ", chưa tính lô hết hạn)");
        }
        BigDecimal before = material.getQtyOnHand();
        BigDecimal remaining = qty;
        List<IssueSlice> slices = new ArrayList<>();
        boolean piece = RawQuantityRules.isPieceUnit(material.getUnit());
        for (RawMaterialLot listed : rawMaterialLotRepository.findFefoUsable(material.getId(), today)) {
            if (remaining.signum() <= 0) {
                break;
            }
            BigDecimal available = listed.getQtyRemaining();
            if (piece) {
                available = RawQuantityRules.wholeUsable(available);
            }
            BigDecimal take = available.min(remaining);
            if (take.signum() <= 0) {
                continue;
            }
            slices.add(issueFromLot(material, listed.getId(), take, refType, refId, actor, note));
            remaining = remaining.subtract(take);
        }
        if (remaining.signum() > 0) {
            throw ApiException.conflict(
                    "Không đủ tồn theo lô cho " + material.getName()
                            + " — còn thiếu " + remaining.setScale(3, RoundingMode.HALF_UP));
        }
        // Báo sau khi xuất xong mọi lô để số còn lại trong thông báo là số cuối.
        rawLowStockNotifier.stockDecreased(material, before, actor);
        return slices;
    }

    /**
     * Dọn “bụi” thập phân trên tồn đơn vị đếm cái (túi, cái…): làm tròn xuống từng lô, trừ
     * {@code qtyOnHand}, ghi sổ ADJUST. Nguyên nhân thường gặp: BOM từng nhân % hao (vd. 1% → trừ
     * 2,020 cái). Chạy lại an toàn — lô đã nguyên thì bỏ qua.
     *
     * @return số lô đã chỉnh
     */
    @Transactional
    public int scrapPieceFractionDust() {
        int fixed = 0;
        Instant now = Instant.now(clock);
        for (RawMaterial listed : rawMaterialRepository.findAllByOrderByCodeAsc()) {
            if (!RawQuantityRules.isPieceUnit(listed.getUnit())) {
                continue;
            }
            RawMaterial material = rawMaterialRepository.findByIdForUpdate(listed.getId()).orElse(null);
            if (material == null) {
                continue;
            }
            BigDecimal before = material.getQtyOnHand();
            boolean touched = false;
            for (RawMaterialLot listedLot : rawMaterialLotRepository.findFefo(material.getId(), true)) {
                BigDecimal remaining = listedLot.getQtyRemaining();
                if (remaining == null || !RawQuantityRules.hasFraction(remaining)) {
                    continue;
                }
                BigDecimal whole = RawQuantityRules.wholeUsable(remaining);
                BigDecimal dust = remaining.subtract(whole);
                if (dust.signum() <= 0) {
                    continue;
                }
                RawMaterialLot lot = rawMaterialLotRepository
                        .findByIdForUpdate(listedLot.getId())
                        .orElse(null);
                if (lot == null) {
                    continue;
                }
                lot.setQtyRemaining(whole);
                rawMaterialLotRepository.save(lot);
                BigDecimal balance = material.getQtyOnHand().subtract(dust).max(BigDecimal.ZERO);
                material.setQtyOnHand(balance);
                rawMaterialRepository.save(material);
                writeLedger(
                        material,
                        lot,
                        RawLedgerEntryType.ADJUST,
                        dust.negate(),
                        balance,
                        REF_PIECE_FRACTION,
                        lot.getId(),
                        null,
                        "Bỏ phần thập phân tồn đếm cái (hao BOM / dữ liệu cũ)",
                        now);
                costingMovementService.recordOutbound(
                        CostItemType.RAW_MATERIAL, material.getId(), dust, REF_PIECE_FRACTION, lot.getId());
                fixed++;
                touched = true;
                log.info(
                        "Scrapped piece fraction on {} lot {} dust={}",
                        material.getCode(),
                        lot.getLotCode(),
                        dust);
            }
            if (touched || RawQuantityRules.hasFraction(material.getQtyOnHand())) {
                BigDecimal inLots = rawMaterialLotRepository.sumRemaining(material.getId());
                material.setQtyOnHand(inLots == null ? BigDecimal.ZERO : inLots);
                rawMaterialRepository.save(material);
                rawLowStockNotifier.stockDecreased(material, before, null);
            }
        }
        return fixed;
    }

    /**
     * Tồn có từ trước khi quản lý theo lô (cộng thẳng {@code qtyOnHand}) → tạo 1 lô "tồn đầu kỳ" cho phần
     * chênh lệch để tổng các lô khớp tổng tồn. Không đổi {@code qtyOnHand}. Chạy lại không tạo trùng.
     *
     * @return số NVL đã tạo lô tồn đầu kỳ
     */
    @Transactional
    public int ensureOpeningLots() {
        int created = 0;
        for (RawMaterial listed : rawMaterialRepository.findAllByOrderByCodeAsc()) {
            RawMaterial material = rawMaterialRepository.findByIdForUpdate(listed.getId()).orElse(null);
            if (material == null) {
                continue;
            }
            BigDecimal inLots = rawMaterialLotRepository.sumRemaining(material.getId());
            BigDecimal gap = material.getQtyOnHand().subtract(inLots == null ? BigDecimal.ZERO : inLots);
            if (gap.signum() == 0) {
                continue;
            }
            if (gap.signum() < 0) {
                log.warn("Raw material {} has lots ({}) above qtyOnHand ({}) — left unchanged",
                        material.getCode(), inLots, material.getQtyOnHand());
                continue;
            }
            String code = OPENING_LOT_CODE;
            for (int i = 2; rawMaterialLotRepository.existsByRawMaterial_IdAndLotCodeIgnoreCase(material.getId(), code); i++) {
                code = OPENING_LOT_CODE + "-" + i;
            }
            Instant now = Instant.now(clock);
            RawMaterialLot lot = new RawMaterialLot();
            lot.setRawMaterial(material);
            lot.setLotCode(code);
            lot.setQtyReceived(gap);
            lot.setQtyRemaining(gap);
            lot.setReceivedAt(now);
            lot.setNote("Tồn đầu kỳ (có trước khi quản lý theo lô)");
            lot = rawMaterialLotRepository.saveAndFlush(lot);

            RawMaterialLedger entry = new RawMaterialLedger();
            entry.setRawMaterial(material);
            entry.setLot(lot);
            entry.setEntryType(RawLedgerEntryType.ADJUST);
            entry.setQtyDelta(gap);
            entry.setBalanceAfter(material.getQtyOnHand());
            entry.setRefType(REF_OPENING);
            entry.setNote("Tồn đầu kỳ");
            entry.setCreatedAt(now);
            rawMaterialLedgerRepository.save(entry);
            created++;
        }
        return created;
    }

    /** Đuôi lô trả lại ở cuối mã: -TL, -TL2, -TL3… (có thể lặp nếu dữ liệu cũ là -TL-TL). */
    private static final Pattern LEFTOVER_SUFFIX = Pattern.compile("(?i)(-TL\\d*)+$");

    /**
     * Mã lô cho nguyên liệu dư trả lại kho: lấy mã lô gốc (bỏ đuôi -TL… nếu lô xuất ra vốn là lô trả lại),
     * rồi chọn mã đầu tiên còn trống của nguyên liệu đó: {@code gốc-TL}, {@code gốc-TL2}, {@code gốc-TL3}…
     */
    public String nextLeftoverLotCode(RawMaterial material, String sourceLotCode) {
        String source = Strings.trimToNull(sourceLotCode);
        String base = source == null ? "" : LEFTOVER_SUFFIX.matcher(source).replaceFirst("");
        if (base.isEmpty()) {
            return autoLotCode(material) + "-TL";
        }
        for (int i = 1; i <= 999; i++) {
            String candidate = base + (i == 1 ? "-TL" : "-TL" + i);
            if (!rawMaterialLotRepository.existsByRawMaterial_IdAndLotCodeIgnoreCase(material.getId(), candidate)) {
                return candidate;
            }
        }
        throw ApiException.conflict("Không sinh được mã lô trả lại cho " + material.getName());
    }

    /** Xem trước {@code count} mã lô kế tiếp trong hôm nay, cùng cách đánh số với lúc nhập kho thật. */
    public List<String> nextLotCodes(Long rawMaterialId, int count) {
        String prefix = autoLotPrefix();
        Set<String> used = new HashSet<>(rawMaterialLotRepository.findLotCodesStartingWith(rawMaterialId, prefix));
        return IntStream.rangeClosed(1, MAX_LOTS_PER_DAY)
                .mapToObj(i -> autoLotCode(prefix, i))
                .filter(code -> !used.contains(code))
                .limit(count)
                .toList();
    }

    private String autoLotPrefix() {
        return "NVL-" + LocalDate.now(clock.withZone(VN)).format(LOT_DAY) + "-";
    }

    private static String autoLotCode(String prefix, int number) {
        return prefix + String.format(Locale.ROOT, "%02d", number);
    }

    private String autoLotCode(RawMaterial material) {
        String prefix = autoLotPrefix();
        for (int i = 1; i <= MAX_LOTS_PER_DAY; i++) {
            String candidate = autoLotCode(prefix, i);
            if (!rawMaterialLotRepository.existsByRawMaterial_IdAndLotCodeIgnoreCase(material.getId(), candidate)) {
                return candidate;
            }
        }
        throw ApiException.conflict("Không sinh được mã lô - vui lòng nhập mã lô");
    }
}
