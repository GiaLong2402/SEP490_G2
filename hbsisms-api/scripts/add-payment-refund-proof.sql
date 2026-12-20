-- Gộp hoàn tiền về Tài chính → Thanh toán (schema hbsisms).
-- Thêm minh chứng (ảnh bill) và liên kết phiếu trả trên dòng hoàn.
--
-- Chạy TRƯỚC khi khởi động backend mới (ddl-auto: validate).
-- Chỉ thêm cột → backend cũ vẫn chạy được.

SET search_path TO hbsisms;

BEGIN;

ALTER TABLE payment ADD COLUMN IF NOT EXISTS proof_url varchar(1000);
ALTER TABLE payment ADD COLUMN IF NOT EXISTS sales_return_id bigint;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_payment_sales_return'
    ) THEN
        ALTER TABLE payment
            ADD CONSTRAINT fk_payment_sales_return
            FOREIGN KEY (sales_return_id) REFERENCES sales_return (id);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_payment_sales_return ON payment (sales_return_id);

-- Backfill: dòng hoàn cũ tạo từ phiếu trả (reference = mã TH-… khi CK, note chứa mã khi TM).
UPDATE payment p
SET sales_return_id = r.id,
    proof_url = coalesce(p.proof_url, r.refund_proof_url)
FROM sales_return r
WHERE p.direction = 'REFUND'
  AND p.sales_return_id IS NULL
  AND p.order_id = r.order_id
  AND r.status = 'REFUNDED'
  AND (p.reference = r.code OR p.note LIKE '%' || r.code || '%');

COMMIT;

-- Kiểm tra
SELECT p.code, p.method, p.amount, r.code AS return_code, p.proof_url IS NOT NULL AS has_proof
FROM payment p
LEFT JOIN sales_return r ON r.id = p.sales_return_id
WHERE p.direction = 'REFUND'
ORDER BY p.id DESC
LIMIT 50;
