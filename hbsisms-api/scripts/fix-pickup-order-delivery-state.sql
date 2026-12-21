-- Sửa đơn NHẬN TẠI CỬA HÀNG bị lệch trạng thái (schema hbsisms).
-- Nguyên nhân:
--   (A) Bấm «Đã nhận» trên dòng giao hàng → đơn chỉ lên DELIVERED, chờ khách bấm trên web / job 24h.
--   (B) Bấm «Hoàn tất quầy» → đơn COMPLETED nhưng đợt «Trọn đơn» checkout web tạo sẵn vẫn READY (Chờ giao),
--       cột Đã giao = 0.
-- Cả hai trường hợp đều đã xuất kho → chỉ đổi trạng thái, KHÔNG trừ kho thêm.
--
-- Chạy trên DB (psql / DBeaver), kiểm tra SELECT trước khi UPDATE.
-- Chạy cùng lúc (hoặc trước) khi deploy bản backend mới: job 24h không còn tự hoàn tất đơn PICKUP.

SET search_path TO hbsisms;

-- 1) (A) Đơn nhận tại cửa hàng đang kẹt ở DELIVERED
SELECT o.id, o.code, o.state, o.payment_status, o.placed_at
FROM sales_order o
WHERE o.fulfillment_method = 'PICKUP'
  AND o.state = 'DELIVERED'
ORDER BY o.id;

-- 2) (B) Đơn đã COMPLETED nhưng còn đợt giao READY
SELECT o.id AS order_id, o.code, d.id AS delivery_id, d.code AS delivery_code, d.state, o.fulfillment_method
FROM sales_order o
JOIN delivery d ON d.order_id = o.id
WHERE o.state = 'COMPLETED'
  AND d.state = 'READY'
ORDER BY o.id, d.id;

BEGIN;

-- 3) (A) DELIVERED → COMPLETED + ghi dòng thời gian
INSERT INTO order_event (order_id, event_type, description, created_by, created_at)
SELECT o.id, 'completed', 'Hệ thống: khách đã nhận tại quầy — hoàn tất đơn', NULL, now()
FROM sales_order o
WHERE o.fulfillment_method = 'PICKUP'
  AND o.state = 'DELIVERED';

UPDATE sales_order o
SET state = 'COMPLETED',
    version = o.version + 1
WHERE o.fulfillment_method = 'PICKUP'
  AND o.state = 'DELIVERED';

-- 4) (B) Đóng đợt READY của đơn COMPLETED; delivered_at = lúc hoàn tất quầy (nếu có)
UPDATE delivery d
SET state = 'DELIVERED',
    delivered_at = coalesce(
            (SELECT max(e.created_at)
             FROM order_event e
             WHERE e.order_id = d.order_id
               AND e.event_type IN ('completed_counter', 'completed')),
            now()),
    version = d.version + 1
FROM sales_order o
WHERE o.id = d.order_id
  AND o.state = 'COMPLETED'
  AND d.state = 'READY';

COMMIT;

-- 5) Kiểm tra lại: cả hai truy vấn phải rỗng
SELECT o.id, o.code
FROM sales_order o
WHERE o.fulfillment_method = 'PICKUP'
  AND o.state = 'DELIVERED';

SELECT o.id, o.code, d.id AS delivery_id
FROM sales_order o
JOIN delivery d ON d.order_id = o.id
WHERE o.state = 'COMPLETED'
  AND d.state = 'READY';
