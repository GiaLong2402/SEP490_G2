-- Gộp PARTNER_DELIVERY → SHOP_DELIVERY ("Giao tận nơi").
-- Runner DeliveryShippingSchemaRunner cũng chạy tương tự khi app khởi động.

UPDATE hbsisms.sales_order
SET fulfillment_method = 'SHOP_DELIVERY'
WHERE fulfillment_method = 'PARTNER_DELIVERY';

UPDATE hbsisms.delivery
SET fulfillment_method = 'SHOP_DELIVERY'
WHERE fulfillment_method = 'PARTNER_DELIVERY';
