# WAC mentor — chốt team & backlog gap

Nguồn: so sánh luồng giá vốn code hiện tại vs hướng mentor (WAC theo tháng + khóa sổ tính lại chuỗi + overhead).  
Mục tiêu: cố định quyết định nghiệp vụ trước khi code; backlog map 1:1 với gap as-is → to-be.

---

## A. Team chốt 6 ý mentor

| # | Chủ đề | Quyết định chốt | Ghi chú |
|---|--------|-----------------|---------|
| 1 | **Trong tháng** | Giữ **WAC liên hoàn** làm **giá tạm** (nhập → xuất SX → hoàn thành lệnh → nhập TP → bán). | Không đổi ý “nhập xong WAC chạy ngay”. |
| 2 | **Khóa sổ** | Một **ĐG NVL chốt tháng** = (GT đầu + GT nhập) / (SL đầu + SL nhập); sau đó **tính lại chuỗi**: lệnh SX → overhead → TP → vốn đơn bán; căn tồn / reset WAC chạy = số đã chốt. | `closePeriod` hiện chỉ `finalizeForClose` trên `cost_item_balance` — chưa đủ. |
| 3 | **Overhead SX tháng** | Lúc khóa sổ **chia vào lệnh** (`overhead_allocated`); vốn TP / COGS sau chốt **đã gồm** overhead. Báo cáo lãi dùng lớp vốn đã chốt, **không** trừ lại cùng khoản. `actual_production_cost` soft-deprecate (complete = 0). | Hiện: `production_overhead_*` chỉ prorate trên báo cáo (`RevenueAnalyticsService`). |
| 4 | **Thước đo chia overhead** | **Theo kg NVL tiêu hao chốt** của lệnh trong tháng (mặc định mentor). Nếu nghiệp vụ ưu tiên khay đạt, đổi một chỗ phân bổ — không đổi chuỗi khóa sổ. | Team có thể đổi sang khay sau; schema/API để `allocationBasis` nếu cần. |
| 5 | **Giá bán** | **Không đổi** khi khóa sổ. Chỉ cập nhật **giá vốn / lãi** (`unit_cost` tạm → `final_unit_cost` hoặc tương đương). | Giá bán tay / bảng giá tách khỏi WAC. |
| 6 | **Lịch sử & truy xuất** | Giữ **số tạm đã dùng lúc SX** + **số chốt sau khóa sổ**. Sổ / ledger lưu đủ: tiền, ngày chứng từ, bình quân sau giao dịch. Lô vật lý vẫn dùng cho truy xuất; COGS tạm ưu tiên **WAC TP**, không chỉ giá lô. | Pain hội đồng: thiếu lịch sử trên ledger. |

**Một câu vận hành:** trong tháng = giá tạm WAC; khóa sổ = ĐG tháng + tính lại lệnh → overhead → TP → đơn; không đụng giá bán.

---

## B. Backlog gap (as-is → to-be)

Ưu tiên P0 = chặn đúng mentor close-chain; P1 = nhất quán vận hành trong tháng; P2 = báo cáo / UX.

### GAP-01 — Leftover: nhập dư khớp giá xuất (P1) — DONE (Phase 1)

| | |
|--|--|
| **As-is** | `ProductionOrderService.applyLeftovers`: trừ lệnh theo WAC (`creditPrice`); cold `-TL` nhập kho bằng **giá lô gốc** (`lotPrice`) → lệch WAC vs giá lô. |
| **To-be** | Dư = giảm xuất đúng **giá lúc xuất (WAC)**; nhận lại kho / WAC cùng thước đo. |
| **Files** | `ProductionOrderService.java` (`leftoverToNewLot`, `leftoverToSourceLots`); `RawMaterialStockService.receive` / `returnToLot` + `CostingMovementService.recordInbound`. |
| **AC** | Credit lệnh = inbound WAC cùng đơn giá; không kéo WAC chạy lệch vì nhập dư bằng giá lô cũ. |

### GAP-02 — COGS bán tạm theo WAC TP (P1) — DONE (Phase 1)

| | |
|--|--|
| **As-is** | `OrderAllocationService.snapshotLineUnitCosts` lấy **`Lot.unitCost`**, không lấy WAC TP chạy. |
| **To-be** | Trong tháng: snapshot **WAC TP tạm**; giá lô chỉ truy xuất. Sau khóa sổ: cập nhật giá vốn chính thức trên dòng đơn. |
| **Files** | `OrderAllocationService.java`; `CostingService` / `CostRunningWacService` (ĐG TP); schema `sales_order_line` (`unit_cost` + cột chốt nếu tách). |
| **AC** | Xuất bán ghi COGS = WAC TP tại thời điểm xuất; sau `closePeriod` có giá vốn chốt (không đổi `unit_price` bán). |

### GAP-03 — `closePeriod` tính lại cả chuỗi (P0)

| | |
|--|--|
| **As-is** | `CostingService.closePeriod`: chỉ `finalizeForClose` trên `cost_item_balance`; **không** đụng WAC chạy, lệnh SX, lô TP, `sales_order_line.unit_cost`, overhead. |
| **To-be** | 1) ĐG NVL chốt tháng → 2) xuất/lệnh `tiền NVL chốt = kg × ĐG` (trừ dư nhất quán) → 3) chia overhead → 4) giá TP/khay chốt → 5) vốn đơn bán chốt → 6) căn tồn / sync WAC chạy → 7) giữ lịch sử tạm. |
| **Files** | `CostingService.closePeriod`; entity lệnh / leftover / FG lot / SO line; migration cột chốt; audit. |
| **AC** | Khóa một kỳ OPEN → số liệu lệnh/TP/đơn/WAC khớp ĐG tháng; reopen vẫn có rule hiện tại (không kỳ sau / không OPEN khác). |

### GAP-04 — `overhead_allocated` vào lệnh lúc chốt (P0)

| | |
|--|--|
| **As-is** | Nhập tháng `production_overhead_month` / `_line`; báo cáo `prorateByBucket` trừ lãi gộp. **Không** vào vốn lệnh / giá TP. |
| **To-be** | Khi khóa sổ: phân bổ tổng tháng vào lệnh (theo kg — chốt #4) → `overhead_allocated`; cộng vào giá thành chốt. Báo cáo: dùng vốn đã gồm OH **hoặc** tách rõ lớp (không double-count). |
| **Files** | `ProductionOverhead*` + schema; `ProductionOrder` (cột mới); `RevenueAnalyticsService`; `closePeriod` orchestration. |
| **AC** | Tổng `overhead_allocated` các lệnh trong tháng = tổng overhead tháng (sai số làm tròn chấp nhận được); lãi báo cáo không trừ trùng. |

### GAP-05 — Ledger / lịch sử đủ sau giao dịch (P2) — DONE schema+API (Phase 2; UI sổ sau)

| | |
|--|--|
| **As-is** | WAC chạy + mirror kỳ OPEN; thiếu lịch sử rõ trên ledger (tiền + ngày CT + BQ sau GD) — pain hội đồng. |
| **To-be** | Mỗi inbound/outbound ghi dòng lịch sử đủ field; tạm vs chốt có thể query được. |
| **Files** | `CostingMovementService`; bảng movement / ledger (schema mới hoặc mở rộng); UI sổ nếu có. |
| **AC** | Audit được chuỗi giá tạm trong tháng và số sau khóa sổ cho cùng mặt hàng. |

### GAP-06 — Đồng bộ báo cáo lãi sau khi vốn gồm overhead (P1, phụ thuộc GAP-03/04)

| | |
|--|--|
| **As-is** | `netProfit = gross − prorate(overhead)`. |
| **To-be** | Nếu COGS đã gồm OH sau chốt: lãi = doanh thu − COGS chốt (không trừ OH lần nữa); kỳ chưa khóa vẫn có thể hiện tạm + OH ước tính — UI ghi chú rõ. |
| **Files** | `RevenueAnalyticsService.java`; DTO analytics. |
| **AC** | Không double-count; kỳ CLOSED vs OPEN hiển thị đúng lớp số. |

---

## C. Thứ tự làm gợi ý

```text
GAP-01 leftover giá xuất
    → GAP-02 COGS WAC TP (trong tháng nhất quán)
        → GAP-03 closePeriod chuỗi (P0)
            → GAP-04 overhead_allocated (P0, trong cùng PR khóa sổ hoặc ngay sau)
                → GAP-06 báo cáo
                    → GAP-05 ledger lịch sử (có thể song song sớm nếu hội đồng cần)
```

## D. Ngoài scope backlog này

- Đổi công thức giá bán / bảng giá khi khóa sổ.
- Thay WAC liên hoàn trong tháng bằng chỉ tính cuối tháng (mentor vẫn dùng giá tạm trong tháng).
- Stocktake A/B/C và % hao hụt — module riêng, không thay quyết định WAC ở trên.
