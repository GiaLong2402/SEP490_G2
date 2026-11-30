-- Chẩn đoán + sửa unit_cost trên dòng đơn COMPLETED (schema hbsisms).
-- Nguyên nhân lãi gộp âm: COGS = unit_cost × qty_khay >> doanh thu.
--
-- Chạy trên DB (psql / DBeaver), kiểm tra SELECT trước khi UPDATE.

SET search_path TO hbsisms;

-- 1) Top dòng đang “lỗ ảo” (giá vốn > giá bán)
SELECT
    o.code,
    o.placed_at::date AS ngay,
    l.qty_khay,
    l.unit_price AS gia_ban,
    l.unit_cost AS gia_von,
    l.line_total AS doanh_thu_dong,
    round(coalesce(l.unit_cost, 0) * l.qty_khay, 2) AS cogs_dong,
    round(l.line_total - coalesce(l.unit_cost, 0) * l.qty_khay, 2) AS lai_gop_dong
FROM sales_order_line l
JOIN sales_order o ON o.id = l.order_id
WHERE o.state = 'COMPLETED'
  AND l.unit_price IS NOT NULL
  AND l.unit_price > 0
  AND coalesce(l.unit_cost, 0) > l.unit_price
ORDER BY (coalesce(l.unit_cost, 0) * l.qty_khay - l.line_total) DESC
LIMIT 50;

-- 2) Sửa: gán giá vốn ≈ 70% giá bán (markup ~30% như cấu hình gợi ý giá)
-- Chỉ đụng dòng COMPLETED có unit_cost null hoặc unit_cost > unit_price.
BEGIN;

UPDATE sales_order_line l
SET unit_cost = round(l.unit_price * 0.70, 2)
FROM sales_order o
WHERE o.id = l.order_id
  AND o.state = 'COMPLETED'
  AND l.unit_price IS NOT NULL
  AND l.unit_price > 0
  AND (l.unit_cost IS NULL OR l.unit_cost > l.unit_price);

-- 3) (Tuỳ chọn) Lô thành phẩm có giá vốn cao hơn list_price variant → kéo về 70% list
UPDATE lot lo
SET unit_cost = round(v.list_price * 0.70, 2)
FROM product_variant v
WHERE v.id = lo.variant_id
  AND lo.unit_cost IS NOT NULL
  AND v.list_price IS NOT NULL
  AND v.list_price > 0
  AND lo.unit_cost > v.list_price;

COMMIT;

-- 4) Kiểm tra lại tổng lãi gộp gần đây
SELECT
    sum(o.total) AS doanh_thu,
    sum(c.cogs) AS cogs,
    sum(o.total) - sum(c.cogs) AS lai_gop
FROM sales_order o
JOIN LATERAL (
    SELECT coalesce(sum(coalesce(l.unit_cost, 0) * l.qty_khay), 0) AS cogs
    FROM sales_order_line l
    WHERE l.order_id = o.id
) c ON true
WHERE o.state = 'COMPLETED'
  AND o.placed_at >= now() - interval '30 days';
