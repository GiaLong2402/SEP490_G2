package com.hbsisms.feature.costing;

import com.hbsisms.feature.inventory.DamageReportRepository;
import com.hbsisms.feature.inventory.GoodsReceiptRepository;
import com.hbsisms.feature.inventory.RawMaterialLotRepository;
import com.hbsisms.feature.inventory.StocktakeRepository;
import com.hbsisms.feature.production.MaterialIssueRepository;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.sales.SalesReturnRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Mã phiếu + đường dẫn trang nội bộ cho cột "Chứng từ" trên sổ giá vốn. */
@Service
@Transactional(readOnly = true)
public class CostMovementRefResolver {

    public record RefInfo(String code, String link) {}

    private final GoodsReceiptRepository goodsReceiptRepository;
    private final SalesOrderRepository salesOrderRepository;
    private final MaterialIssueRepository materialIssueRepository;
    private final ProductionOrderRepository productionOrderRepository;
    private final RawMaterialLotRepository rawMaterialLotRepository;
    private final StocktakeRepository stocktakeRepository;
    private final SalesReturnRepository salesReturnRepository;
    private final DamageReportRepository damageReportRepository;

    public CostMovementRefResolver(
            GoodsReceiptRepository goodsReceiptRepository,
            SalesOrderRepository salesOrderRepository,
            MaterialIssueRepository materialIssueRepository,
            ProductionOrderRepository productionOrderRepository,
            RawMaterialLotRepository rawMaterialLotRepository,
            StocktakeRepository stocktakeRepository,
            SalesReturnRepository salesReturnRepository,
            DamageReportRepository damageReportRepository) {
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.salesOrderRepository = salesOrderRepository;
        this.materialIssueRepository = materialIssueRepository;
        this.productionOrderRepository = productionOrderRepository;
        this.rawMaterialLotRepository = rawMaterialLotRepository;
        this.stocktakeRepository = stocktakeRepository;
        this.salesReturnRepository = salesReturnRepository;
        this.damageReportRepository = damageReportRepository;
    }

    public static String key(String refType, Long refId) {
        return refType + ":" + refId;
    }

    public Map<String, RefInfo> resolve(Collection<CostMovement> movements) {
        Map<String, Set<Long>> idsByType = movements.stream()
                .filter(m -> m.getRefType() != null && m.getRefId() != null)
                .collect(Collectors.groupingBy(
                        CostMovement::getRefType,
                        Collectors.mapping(CostMovement::getRefId, Collectors.toSet())));
        Map<String, RefInfo> out = new HashMap<>();
        idsByType.forEach((type, ids) -> {
            switch (type) {
                case "goods_receipt" -> goodsReceiptRepository.findAllById(ids).forEach(r ->
                        out.put(key(type, r.getId()), new RefInfo(r.getCode(), "/receipts/" + r.getId())));
                case "sales_order" -> salesOrderRepository.findAllById(ids).forEach(o ->
                        out.put(key(type, o.getId()), new RefInfo(o.getCode(), "/orders/" + o.getId())));
                case "production_order" -> productionOrderRepository.findAllById(ids).forEach(o ->
                        out.put(key(type, o.getId()), new RefInfo(o.getCode(), "/production-orders/" + o.getId())));
                case "material_issue" -> materialIssueRepository.findAllById(ids).forEach(i -> {
                    Long orderId = i.getProductionOrder() == null ? null : i.getProductionOrder().getId();
                    out.put(
                            key(type, i.getId()),
                            new RefInfo(i.getCode(), orderId == null ? null : "/production-orders/" + orderId));
                });
                case "raw_lot_discard", "piece_fraction_scrap" -> rawMaterialLotRepository.findAllById(ids).forEach(l -> {
                    Long receiptId = l.getReceipt() == null ? null : l.getReceipt().getId();
                    out.put(
                            key(type, l.getId()),
                            new RefInfo(l.getLotCode(), receiptId == null ? null : "/receipts/" + receiptId));
                });
                case "stocktake" -> stocktakeRepository.findAllById(ids).forEach(s ->
                        out.put(key(type, s.getId()), new RefInfo(s.getCode(), "/stocktakes/" + s.getId())));
                case "sales_return" -> salesReturnRepository.findAllById(ids).forEach(r ->
                        out.put(key(type, r.getId()), new RefInfo(r.getCode(), "/returns")));
                case "damage_report" -> damageReportRepository.findAllById(ids).forEach(d ->
                        out.put(key(type, d.getId()), new RefInfo(d.getCode(), "/damage")));
                default -> {
                    // Không có trang chi tiết (expire_job, opening_balance...): giữ nhãn + #id.
                }
            }
        });
        return out;
    }
}
