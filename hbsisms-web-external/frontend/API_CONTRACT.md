# Hợp đồng API phía khách — web external

Tài liệu cho người làm backend các task **Khách mua hàng** (Duy) và **Thanh toán PayOS** (Long), Inter 2.
Frontend đã dựng xong giao diện; mỗi endpoint dưới đây đã có hàm gọi sẵn trong `src/api/` và có **mock** để chạy thử.

> Base URL: `/api/v1`. Mọi endpoint `/me/**`, `/checkout`, `/payments/payos/**` (trừ webhook) cần JWT của khách (role `customer`).
> Hiện role `customer` chưa có quyền nào (`DefaultRoles`), nên cần mở các endpoint này cho khách và **luôn lọc theo khách đang đăng nhập** (đơn của người khác → 404).

## Cách frontend tổ chức (để nối nhanh)

```
Trang  →  src/hooks/useAsync.js  →  src/api/<domain>.js  →  fetch thật  (hoặc mock khi VITE_USE_MOCK=true)
                                          ↓
                              src/api/mappers/<domain>.js   (DTO backend → dữ liệu giao diện)
```

| Muốn đổi… | Sửa ở đâu |
|---|---|
| URL / method / body gửi đi | `src/api/<domain>.js` |
| Tên field backend trả về | `src/api/mappers/<domain>.js` (trang không cần sửa) |
| Nhãn / màu trạng thái | `src/constants/orderStatus.js` |
| Dữ liệu giả để chạy thử | `src/api/mock/data.js`, `src/api/mock/index.js` |

**Bật mock khi dev:** tạo `frontend/.env.development.local` (không commit) với `VITE_USE_MOCK=true`, chạy lại `npm run dev`.
Mock chỉ chặn các endpoint trong tài liệu này; `/products`, `/auth/**` vẫn gọi backend thật. Bản build không chứa mock.
Kịch bản mock qua URL: `?mock=shortage | pay-pending | pay-cancelled | pay-failed | pay-expired | empty`.

**Catalog `/products` (guest):**
- `GET /products` (list): mỗi variant `available` = **0|1** (còn/hết) — dùng cho thẻ sản phẩm.
- `GET /products/slug/{slug}` và `GET /products/{id}` (chi tiết): `available` = **số khay tồn thật** — FE hiện “N khay có sẵn”; vẫn cho đặt vượt tồn → checkout 409 + gửi yêu cầu.

## Checklist khi làm xong 1 endpoint (người làm backend tự kiểm)

1. **URL + method** đúng bảng ở mục tương ứng. Khác thì sửa đúng 1 dòng trong `src/api/<domain>.js` và cập nhật tài liệu này.
2. **Tên field JSON** đúng như tài liệu (camelCase, enum viết HOA như backend: `PENDING`, `SHOP_DELIVERY`…). Khác thì sửa trong `src/api/mappers/<domain>.js`.
3. **Quyền:** gọi được bằng token của tài khoản `customer`; dữ liệu chỉ của chính khách đó (thử mã đơn của khách khác → 404).
4. **Tắt mock** (`VITE_USE_MOCK` không bật), chạy backend + `npm run dev`, đăng nhập khách, mở màn liên quan:
   - Mở **Console** của trình duyệt (F12). Nếu backend trả thiếu field giao diện cần, sẽ có dòng
     `[API] … thiếu field: … — xem API_CONTRACT.md § …` → bổ sung field hoặc sửa mapper. Không còn dòng `[API]` là khớp.
   - Màn hiện dữ liệu thật, không còn ô "Chưa tải được dữ liệu".
5. **Lỗi nghiệp vụ** trả đúng mã + `message` tiếng Việt (409 thiếu hàng có `shortages`, 400 validate có `errors`).
6. Đổi cột **Trạng thái nối** ở cuối tài liệu thành "Đã nối".

| Màn cần mở để kiểm | Endpoint |
|---|---|
| Tài khoản (form hồ sơ) | § 1a Hồ sơ / đổi SĐT |
| Tài khoản → Sổ địa chỉ; Thanh toán bước 1 | § 1 Địa chỉ |
| Đơn & Yêu cầu (tab Đơn hàng) → Chi tiết đơn → Hủy đơn; Biên lai | § 2 Đơn hàng |
| Đơn & Yêu cầu (tab Yêu cầu) → Chi tiết yêu cầu | § 3 Yêu cầu |
| Giỏ hàng → Thanh toán → "Đặt hàng & thanh toán" | § 4 Checkout |
| Màn quét QR → "Mở trang thanh toán PayOS" → trang Kết quả thanh toán | § 5 PayOS |

**Lỗi:** frontend đọc đúng `ErrorResponse` hiện có `{ status, message, errors }` — `message` hiện cho khách, `errors` (field → message) hiện dưới từng ô của form.

---

## 0b. Duy trì đăng nhập (Long)

File FE: `src/api/auth.js`, `src/api/client.js` (`tokenStore`), `src/context/AuthContext.jsx`.

| Method | URL | Body | Trả về |
|---|---|---|---|
| POST | `/auth/login/otp` | `{ idToken, keepLoggedIn? }` | `LoginResponse { token, expiresAt, user }` |
| POST | `/auth/register/otp` | `{ idToken, fullName, email?, keepLoggedIn? }` | `LoginResponse` (201) |
| POST | `/auth/refresh` | — (cần Bearer) | `LoginResponse` — token mới **cùng loại** token đang dùng |

- `keepLoggedIn=true` + tài khoản **khách hàng** → token 30 ngày (`JWT_REMEMBER_TTL`, mặc định `P30D`). Nhân viên luôn nhận token thường (8 giờ, `JWT_TTL`).
- FE: có tick → lưu `localStorage`, mỗi lần mở web gọi `/auth/refresh` để gia hạn thêm 30 ngày. Không tick → lưu cookie phiên (đóng trình duyệt là đăng xuất), không gọi refresh.
- `keepLoggedIn` không gửi / `false` → như cũ (token 8 giờ). Token hết hạn hoặc đã đăng xuất → `/auth/refresh` trả 401.

## 1a. Hồ sơ — task "Hồ sơ & địa chỉ của tôi" (Duy)

File FE: `src/api/profile.js`. Dùng ở trang Tài khoản.

| Method | URL | Body | Trả về |
|---|---|---|---|
| PATCH | `/me/profile` | `{ fullName, email? }` | `CurrentUserResponse` (có `phone`) |
| POST | `/me/phone` | `{ idToken }` | `CurrentUserResponse` sau khi đổi SĐT |

- Đổi SĐT bắt buộc OTP Firebase/stub (`idToken`); SĐT trùng tài khoản khác → 409.
- `GET /auth/me` và mọi `CurrentUserResponse` trả thêm field `phone`.
- Toggle thông báo email trên UI **không** persist (chưa có API).

## 1a-bis. Thông báo (chuông) — báo giá / đơn tạo hộ

File FE: `src/api/notifications.js` · `NotificationBell`.

| Method | URL | Body | Trả về |
|---|---|---|---|
| GET | `/notifications` | — | `NotificationResponse[]` (tối đa 30, mới nhất trước) |
| POST | `/notifications/{id}/read` | — | 204 |
| POST | `/notifications/read-all` | — | 204 |

`NotificationResponse`: `{ id, userId, type, title, body, link, isRead, createdAt }`.

Khi nhân viên **Gửi báo giá cho khách** (`PATCH /quotes/{id}/status` → `sent`), backend ghi thông báo `type=quote-sent` cho `customer.accountUser` (khách có tài khoản portal). `link` = `/yeu-cau/{requestCode}` nếu gắn yêu cầu, không thì `/don-hang`. Khách không có tài khoản portal → không ghi thông báo.

Khi nhân viên **Tạo đơn hộ** (`POST /orders` hoặc chuyển báo giá → đơn) cho khách đã có tài khoản portal, backend ghi thông báo `type=order-confirmed`. `link` = `/don-hang/{orderCode}`. Khách vãng lai / không có tài khoản / chính khách tự đặt → không ghi thông báo.

Khi cửa hàng **ghi nhận hoàn tiền** (thủ công #40 hoặc theo phiếu trả) → thông báo `type=order-refunded` ("Đã hoàn tiền đơn hàng", body có số tiền hoàn). Khi **khách tự hủy** đơn đã thu tiền / đã cọc được hoàn → thông báo xác nhận `type=order-cancelled` cho khách; đồng thời Sales + Chủ nhận thông báo kèm lý do khách nêu (khi có tiền liên quan hoặc cửa hàng đã xác nhận đơn). `link` = `/don-hang/{orderCode}`.

## 1. Địa chỉ — task "Hồ sơ & địa chỉ của tôi" (Duy)

File FE: `src/api/addresses.js`, mapper `mappers/address.js`. Dùng ở Sổ địa chỉ + bước 1 Thanh toán.

| Method | URL | Body | Trả về |
|---|---|---|---|
| GET | `/me/addresses` | — | `AddressResponse[]` (mảng hoặc `{ items }` đều được) |
| POST | `/me/addresses` | `AddressRequest` | `AddressResponse` |
| PUT | `/me/addresses/{id}` | `AddressRequest` | `AddressResponse` |
| DELETE | `/me/addresses/{id}` | — | 204 |

- Dùng lại `AddressRequest` / `AddressResponse` đã có (`feature/customer/dto`). FE gửi `kind: "SHIPPING"`.
- "Đặt làm mặc định" = `PUT` với `isDefault: true` → backend bỏ mặc định các địa chỉ khác (1 mặc định / khách).
- Địa chỉ đầu tiên luôn là mặc định. Xóa địa chỉ mặc định khi còn địa chỉ khác → 409 kèm `message`.

## 2. Đơn hàng — task "Đơn của tôi" + "Khách hủy đơn chưa thanh toán" (Duy)

File FE: `src/api/orders.js`, mapper `mappers/order.js`. Dùng ở Đơn & Yêu cầu, Chi tiết đơn, Biên lai.

**Đã nối (#29 list/detail):** `GET /me/orders`, `GET /me/orders/{code}` (JWT + `MeCustomerResolver`). Enums trên `/me` là **UPPERCASE**. List trả kèm `lines` (+ `imageUrl` nếu có). Seed: `DH-DEMO-001` / `DH-DEMO-C{id}`.

**Đã nối (#30 hủy đơn):** `POST /me/orders/{code}/cancel` body `{ "reason": "..." }` (bắt buộc). `canCancel` khi state trước `TO_SHIP`: (1) `PENDING`/`CONFIRMED` chưa trả, (2) `DEPOSITED` + `IN_PRODUCTION` / `AWAITING_SETTLEMENT`, hoặc (3) `PAID`/`PARTIAL` (gồm `PREPARING`). Field `depositCancelOutcome`: `NONE` | `FORFEIT` | `REFUND`. Hủy chưa cọc → `UNPAID`; đã cọc + SX chưa duyệt → `REFUND_PENDING` + `needsRefund`; đã cọc + SX đã duyệt / tất toán → giữ `DEPOSITED` (mất cọc); đã `PAID` → `REFUND_PENDING`. Luôn giải phóng hold + hủy link PayOS PENDING. Thiếu lý do → 400; hủy lần 2 / không đủ điều kiện → 409. `cancelReason` (string | null): lý do hủy lấy từ sự kiện `cancelled` / `expired` / `deposit_expired` mới nhất — chỉ có khi state `CANCELLED`/`EXPIRED`.

| Method | URL | Trả về |
|---|---|---|
| GET | `/me/orders?page=1&pageSize=100` | `PageResponse<MeOrderDetailResponse>` (có `lines`) |
| GET | `/me/orders/{code}` | `MeOrderDetailResponse` (theo **mã đơn**, không theo id) |
| POST | `/me/orders/{code}/cancel` | Body `{ reason }`; `MeOrderDetailResponse` sau khi hủy; thiếu lý do → 400; không hủy được → 409 |
| POST | `/me/orders/{code}/confirm-received` | `MeOrderDetailResponse`; `DELIVERED` → `COMPLETED`; sai trạng thái → 409. Đơn `PICKUP` → 409 (nhân viên hoàn tất khi khách lấy tại quầy; `canConfirmReceived` luôn `false`) |

Field FE đọc: `id, code, state, paymentStatus, fulfillmentMethod, subtotal, discountTotal, shippingFee, shippingFeeReference, shippingPayOnDelivery, total, paidAmount, placedAt, holdExpiresAt, isPreorder, depositAmount, depositPercent, depositDueAt, note, cancelReason, canCancel, depositCancelOutcome, canConfirmReceived, customer{name,phone}, address, deliveries[]{scheduledDate,timeWindow,state,shipperType,shipperName,carrierPhone,driverName,driverPhone,driverLicensePlate,pickupStopName,pickupStopAddressText,pickupStopDistanceKm}, payments[]{method,direction,status,paidAt,checkoutUrl,payosOrderCode}, events[]{id,eventType,description,createdAt}, lines[]{productName,qtyKhay,unitPrice,lineTotal,imageUrl?}`.

Đơn gửi nhà xe: `shipperName` / `carrierPhone` / `driver*` / `pickupStop*` chỉ có sau khi cửa hàng bắt đầu gửi (`state` chuyến ≥ GOING).

Trạng thái hiển thị (`constants/orderStatus.js` → `orderUiStatus`):

| OrderState + PaymentStatus | Khách thấy |
|---|---|
| `PENDING` + chưa `PAID` | Chờ thanh toán |
| `PENDING` đã trả, `CONFIRMED`, `PREPARING` | Đang chuẩn bị |
| `TO_SHIP`, `PARTIAL` | Đang giao / sẵn sàng lấy |
| `DELIVERED` | Chờ xác nhận (khách bấm «Đã nhận hàng»; quá 24h kể từ giao đủ → hệ thống tự COMPLETED — xem `/chinh-sach#giao-hang`) |
| `COMPLETED` | Hoàn thành |
| `CANCELLED` | Đã hủy |

Hủy đơn (#30+#38): khi `canCancel` — chờ thanh toán hoặc đã cọc (SX/tất toán). UI: nút **Hủy đơn** trong card thanh toán/cọc + `CancelOrderDialog` (nhánh mất cọc / hoàn cọc theo `depositCancelOutcome`); bước QR checkout vẫn hủy được khi chưa trả.

## 3. Yêu cầu mua vượt tồn — task "Gửi yêu cầu mua vượt tồn" (Duy)

File FE: `src/api/salesRequests.js`, mapper `mappers/salesRequest.js`. Dùng ở tab Yêu cầu, Chi tiết yêu cầu, hộp thoại thiếu hàng.

**Đã nối:** `GET/POST /me/sales-requests`, `GET /me/sales-requests/{code}` (JWT + `MeCustomerResolver`). Status trên `/me` là **UPPERCASE** (`NEW`…); staff `/sales-requests` vẫn lowercase. Dòng hàng qua `lines` (persist `sales_request_line`). Seed demo: `YCM-DEMO-001` cho KH-001.

| Method | URL | Body / Trả về |
|---|---|---|
| GET | `/me/sales-requests?page=1&pageSize=100` | `PageResponse<MeSalesRequestResponse>` (list: `lines=[]`) |
| GET | `/me/sales-requests/{code}` | `MeSalesRequestResponse` (có `lines`; + `quote` nếu đã gắn báo giá) |
| POST | `/me/sales-requests` | body dưới → `MeSalesRequestResponse` (status `NEW`) |
| POST | `/me/sales-requests/{code}/accept` | Khách đồng ý báo giá `SENT` → tạo đơn, status `ORDERED` + `orderCode` |
| POST | `/me/sales-requests/{code}/reject` | body `{ rejectReason }` bắt buộc → status `REJECTED`; cửa hàng xem lý do trên màn yêu cầu nội bộ |

```json
{
  "channel": "WEB",
  "summary": "Chả Cá · Khay 500 g × 3 khay (còn 1)",
  "neededDate": "2026-11-13",
  "requestedQty": 3,
  "availableQty": 1,
  "contactPhone": "0912345678",
  "lines": [{ "variantId": 12, "unit": "pack", "qty": 3 }]
}
```

- Body lưu: `summary?`, `neededDate`, `requestedQty?`, `availableQty?`, `contactPhone?`, `lines?` (channel portal cố định `WEB`). Cần `summary` và/hoặc `lines`.
- Portal bulk / thiếu hàng: gửi `lines` (unit `pack`|`case`). Khi gửi cả `availableQty` vẫn yêu cầu `requestedQty > availableQty`.
- Response: `lines[]` (`id, variantId, sku, productName, packLabel, packPerCase, unit, qty, qtyKhay, fulfillableQty, shortageQty`); `quote?` (`code, status, total, validUntil, lines[{ productName, packLabel, qtyKhay, unitPrice, lineTotal, priceBasis }]`) khi đã gắn báo giá.
- Nhãn: `NEW` Đang xem xét · `QUOTING` Đang báo giá · `ORDERED` Đã chốt · `REJECTED` Không đáp ứng được · `CLOSED` Đã đóng.

## 4. Checkout — task "Checkout" (Duy)

File FE: `src/api/checkout.js`. Dùng ở bước "Đặt hàng & thanh toán".

`POST /checkout` — header **`Idempotency-Key: <uuid>`** (FE tạo 1 key cho 1 lần đặt; bấm lại cùng key → trả lại đơn cũ, không tạo đơn mới). FE cũng gửi **`X-Cart-Session`** để backend xóa giỏ server sau khi tạo đơn.

**Đã nối (#27):** backend tạo `ONLINE_B2C` `PENDING` + `WAITING`, hold FEFO 15 phút, snapshot giá. `checkoutUrl` / `qrCode` hiện là **stub** (trỏ trang kết quả FE) — Long thay bằng PayOS thật (#33).

```json
{
  "fulfillmentMethod": "SHOP_DELIVERY",
  "shipAddressId": 1,
  "requestedDate": "2026-11-13",
  "timeWindow": "10:00-12:00",
  "note": "Gọi trước khi giao",
  "paymentMethod": "PAYOS",
  "lines": [{ "variantId": 12, "qtyKhay": 2 }]
}
```

`fulfillmentMethod`: `SHOP_DELIVERY` | `PICKUP` (khi `PICKUP`, `shipAddressId = null`).
`timeWindow`: một trong `08:00-10:00`, `10:00-12:00`, `14:00-16:00`, `16:00-18:00`.
FE gửi kèm `unitPrice, productName, packLabel, imageUrl` trong `lines` chỉ để mock hiển thị — **backend bỏ qua, tự tính giá bằng PriceResolver**.

**201**
```json
{
  "order": { "...": "OrderDetailResponse (state PENDING, paymentStatus WAITING, holdExpiresAt)" },
  "payment": {
    "payosOrderCode": 131000,
    "amount": 260000,
    "checkoutUrl": "https://pay.payos.vn/web/…",
    "qrCode": "000201010212…",
    "expiresAt": "2026-11-10T07:15:00Z"
  }
}
```

**409 thiếu hàng** — FE mở hộp thoại thiếu hàng:
```json
{ "status": 409, "message": "Một số sản phẩm không đủ hàng",
  "shortages": [{ "variantId": 12, "requestedQty": 3, "availableQty": 1 }] }
```

Đơn tạo xong: backend xóa giỏ theo `X-Cart-Session`; FE cũng `clearCart()` trên client.

## 4a. Giỏ hàng — chặn chọn quá tồn (Long)

File FE: `src/api/cart.js` (`mapCart`). Mọi API giỏ (`GET /carts/current`, thêm / sửa / xóa dòng) trả mỗi dòng `items[]` thêm:

| Field | Ý nghĩa |
|---|---|
| `availableQty` | Số khay còn bán được của quy cách, bỏ lô đã hết hạn (cùng cách đếm với `POST /checkout`). |

- FE (`CartPage`, `ProductBuyBox`) không cho chọn quá số này: tự kéo về mức tối đa, báo góc phải và gợi ý "Đặt số lượng lớn".
- Trang chi tiết dùng `variants[].available` của API sản phẩm, trừ số khay quy cách đó đang có trong giỏ.
- Backend **không** chặn ở API giỏ; khi đặt hàng vẫn kiểm tra tồn như mục 4.

## 4b. Giỏ hàng theo tài khoản (Long)

| Trạng thái | Giỏ nào | Header |
|---|---|---|
| Chưa đăng nhập | Giỏ tạm của máy | `X-Cart-Session` bắt buộc |
| Đã đăng nhập (JWT khách) | Giỏ của **tài khoản** — máy nào, ai đăng nhập tài khoản đó cũng thấy cùng giỏ; giá riêng của khách áp ngay trong giỏ | `X-Cart-Session` bỏ qua |

- `POST /carts/current/merge` (cần JWT khách; gửi kèm `X-Cart-Session` nếu có) → gộp giỏ tạm của máy vào giỏ tài khoản rồi bỏ giỏ tạm; trùng quy cách thì cộng số lượng, không vượt số còn bán được (không giảm số tài khoản đã có). Trả `CartResponse` của giỏ tài khoản. Không phải khách → 403.
- FE (`CartContext`): đăng nhập → gọi merge; đăng xuất → đổi mã `X-Cart-Session` trên máy (`resetCartSession`) → giỏ về 0, người sau dùng máy không thấy giỏ tài khoản vừa rồi.
- `POST /checkout` thành công → làm trống giỏ tài khoản + giỏ tạm theo `X-Cart-Session` (không bao giờ làm hỏng đơn vừa tạo).

## 5. PayOS — task "Trạng thái khi khách quay về" + tạo lại link (Long)

File FE: `src/api/payments.js`. Dùng ở màn quét QR (bước 4) và trang kết quả `/thanh-toan/ket-qua`.

| Method | URL | Trả về |
|---|---|---|
| GET | `/payments/payos/return?orderCode={payosOrderCode}` | `{ payosOrderCode, status, amount, paidAt, order: OrderDetailResponse }` |
| POST | `/payments/payos/{payosOrderCode}/link` | `{ payosOrderCode, amount, checkoutUrl, qrCode, expiresAt, order }` |

- `status`:
  - `PAID` — đã thanh toán, đơn còn hiệu lực.
  - `PENDING` — chưa có tiền, còn trong giờ giữ hàng hoặc 2 phút ân hạn → FE hỏi tiếp.
  - `EXPIRED` — hết giờ + ân hạn mà chưa có tiền, hoặc job đã hủy đơn vì hết hạn (event `expired`).
  - `CANCELLED` — đơn bị khách / cửa hàng hủy (`order.state = CANCELLED`), hoặc link bị hủy trên PayOS khi đơn còn.
  - `REFUND` — đã nhận tiền nhưng đơn đã hủy (tiền về muộn) → cửa hàng hoàn tiền.
  - `FAILED` — giao dịch lỗi.
- **returnUrl / cancelUrl** gửi PayOS = `https://<web-external>/thanh-toan/ket-qua` (PayOS tự gắn `?code=&id=&cancel=&status=&orderCode=`).
  Trang này **không tin `status` trên URL** — chỉ đọc `orderCode` rồi gọi API trên; payment còn `PENDING` thì backend **luôn hỏi PayOS trước** khi kết luận.
- **Mốc thời gian QR** (giờ giữ hàng `payment_hold_minutes` = 15, ân hạn `payment_grace_minutes` = 2; FE: `constants/orderStatus.js`):
  - còn 1 phút: màn QR nhắc sắp hết giờ;
  - còn 10 giây: **che QR** (không vẽ mã, ẩn nội dung chuyển khoản, ẩn nút hủy), hiện "Mã QR đã đóng, đang kiểm tra giao dịch" với hai trường hợp đã / chưa chuyển khoản; thẻ đơn hiện "Đang kiểm tra thanh toán" (vẫn ở chip Chờ thanh toán);
  - link PayOS hết hạn ở giờ giữ hàng **+ 2 phút**; job chỉ hủy đơn sau mốc này (vẫn hỏi PayOS trước) → khách quét QR sát giờ vẫn kịp trả;
  - FE coi là hết hạn sau giờ giữ hàng + 3 phút (2 phút ân hạn + 1 nhịp job).
- FE hỏi lại: màn QR mỗi 5 giây (mỗi 3 giây khi QR đã đóng) → khác `PENDING` thì sang trang kết quả; trang kết quả mỗi 2 giây (tối đa 5 lần, hoặc tới khi hết thời gian kiểm tra).
- "Thanh toán lại" (khi `CANCELLED`/`FAILED` mà đơn còn) gọi `POST …/link`: link cũ còn hạn → trả link cũ.
- `qrCode`: FE vẽ QR thật bằng `qrcode.react` trong `PaymentStep.jsx` (chuỗi VietQR/EMV hoặc URL ảnh từ PayOS).
- Đồng hồ đếm ngược dùng `expiresAt` (= `holdExpiresAt`, mốc 15 phút khách thấy), không cố định 15 phút.
- **Job hết hạn (#37):** mỗi phút quét đơn quá `holdExpiresAt` + ân hạn → hỏi PayOS; đã `PAID` thì ghi nhận; chưa trả thì hủy link, nhả hold, hủy đơn, ghi event `expired`. Ops: `POST /sales/hold-expire`.
- **Cửa hàng hủy đơn (#38):** `POST /orders/{id}/cancel` khóa luôn link PayOS còn chờ (giống khách tự hủy).
- **Tiền về muộn (#35):** payment đã hủy (hoặc đơn đã hủy) mà PayOS báo đã trả → ghi nhận tiền, không bao giờ tự giao:
  - đơn hủy vì **hết hạn** → thử giữ lại đủ hàng; đủ → đơn chạy tiếp (event `late_paid_reheld`); thiếu → nhả phần giữ dở, đơn vẫn hủy;
  - đơn bị **khách / cửa hàng hủy** → không cứu đơn;
  - trường hợp phải hoàn: đơn `REFUND_PENDING`, payment `rawPayload.needsRefund`, event `needs_refund`, thông báo cho Chủ (bảng `notification`); Chủ hoàn qua "Ghi nhận hoàn tiền" (#40). Khách thấy "Đã hủy" + "cửa hàng sẽ liên hệ hoàn tiền".
- **Lệch số tiền (#34):** khách có thể sửa số tiền trong app ngân hàng. Backend so tiền thực nhận (webhook `amount`; khi hỏi PayOS thì `amountPaid`, không có thì cộng `transactions[].amount`) với tiền đơn:
  - **thừa** → vẫn tính đã thanh toán; payment ghi đúng tiền thực nhận, `reconcileFlag=OVER`, ghi chú "thừa Xđ, cần hoàn lại", báo Chủ. Webhook tới sau khi đã xác nhận vẫn được soi lại (và lưu vào `rawPayload.webhook` làm bằng chứng);
  - **thiếu** → không tính đã thanh toán, `reconcileFlag=SHORT`, báo Chủ.
  - Chi tiết đơn: `paidAmount > total` → khách thấy "Bạn đã chuyển …, nhiều hơn tiền đơn …, cửa hàng sẽ liên hệ hoàn lại phần thừa" (tự ẩn khi đã hoàn).
- **Ghi nhận hoàn (#40):** nội bộ `POST /payments/refund` — tạo phiếu `direction=refund` (TM/CK), clear `needsRefund`, cập nhật `paymentStatus` đơn (`refunded` khi net=0). Không gọi PayOS refund API; không tự hủy đơn.

## 6. Chính sách cửa hàng (khách chưa đăng nhập cũng đọc được)

File FE: `src/api/policySettings.js` → `normalizePolicySettings` trong `src/content/storePolicies.js` (thiếu field → dùng `DEFAULT_POLICY_SETTINGS`). Dùng ở trang `/chinh-sach`, tóm tắt cọc, đăng ký.

| Method | URL | Trả về |
|---|---|---|
| GET | `/storefront/policy-settings` | `{ alwaysFreeShipMaxKm, freeShipMaxKm, freeShipThreshold, busHandoffKm, maxDeliveryKm, busFeeNotice, depositPercent, depositPaymentHours, largeOrderQtyThreshold, largeOrderValueThreshold, deliveryFailRefundPercent, feeBands[], storeName, storeAddress, storePhone, storeOpeningHours }` |

- `storeName`, `storeAddress`, `storePhone`, `storeOpeningHours` = cấu hình admin `store_name`, `store_address`, `store_phone`, `store_opening_hours` (Quản trị → Cấu hình → Thông tin cửa hàng). `storePhone` / `storeOpeningHours` = `null` khi admin để trống → FE ẩn dòng đó. Dùng ở trang thanh toán (nhận tại cửa hàng), chi tiết đơn nhận tại cửa hàng, biên lai, trang Liên hệ, mục "Liên hệ" của trang chính sách.

- `deliveryFailRefundPercent` (int 1–100, mặc định 70) = cấu hình admin `delivery_fail_refund_percent`: % tiền hàng hoàn cho khách khi giao thất bại sau khi hàng đã gửi đi (cửa hàng tự giao hoặc gửi nhà xe). Cùng số Chủ dùng khi hoàn ở trang Hoàn hàng nội bộ. Hiện ở mục "Đổi trả".

---

## Trạng thái nối

| Mục | FE | Backend |
|---|---|---|
| Hồ sơ + đổi SĐT | Đã nối | `/me/profile`, `/me/phone` + `phone` trên `/auth/me` |
| Địa chỉ | Đã nối | `/me/addresses` |
| Đơn của tôi (#29) | Đã nối | `/me/orders` list + detail |
| Hủy đơn chưa TT (#30+#38) | Đã nối | `POST /me/orders/{code}/cancel` (+ hủy link PayOS) |
| Yêu cầu | Đã nối | `/me/sales-requests` (+ staff `/sales-requests`) |
| Checkout | Đã nối | `POST /checkout` (+ Idempotency-Key, hold FEFO, stub PayOS) |
| PayOS create link (#33) | Đã nối | `POST /checkout` + `POST /payments/payos/{orderCode}/link` |
| PayOS webhook (#34+#35) | — | `POST /payments/payos/webhook` (muộn sau hủy: re-hold hoặc `needs_refund`) |
| PayOS return (#36) | Đã nối | `GET /payments/payos/return?orderCode=` (JWT; PENDING → hỏi lại PayOS) |
| PayOS hold expire (#37) | — | Job + `POST /sales/hold-expire` (hỏi PayOS → hủy link / hủy đơn) |
| Ghi nhận hoàn (#40) | Internal PaymentsPage | `POST /payments/refund` (clear `needsRefund`, `paymentStatus`) |
