/**
 * Chính sách cửa hàng Hòa Bình — nguồn chữ dùng chung
 * (trang /chinh-sach, đăng ký, tóm tắt cọc/hủy).
 */

export const POLICY_PATH = '/chinh-sach'

/** Anchor ids — khớp section trên PolicyPage */
export const POLICY_ANCHORS = {
  intro: 'gioi-thieu',
  order: 'dat-hang',
  delivery: 'giao-hang',
  deposit: 'dat-coc',
  cancel: 'huy-don',
  payment: 'thanh-toan',
  returns: 'doi-tra',
  privacy: 'bao-mat',
  contact: 'lien-he',
}

export function policyHash(anchorId) {
  return `${POLICY_PATH}#${anchorId}`
}

/** Bullet ngắn cho form đăng ký */
export const POLICY_REGISTER_SUMMARY = [
  'Giao hàng theo km: ≤2km freeship; 2–30km phí ship cửa hàng tính vào đơn; trên 30km gửi nhà xe (bạn trả nhà xe); trên 150km không giao.',
  'Đơn đặt trước / thiếu hàng: cọc 30% theo vùng (≤2km: tiền hàng; 2–30km: hàng + ship shop; nhà xe: chỉ tiền hàng).',
  'Đã cọc mà hủy theo yêu cầu khách: mất toàn bộ tiền cọc, hàng trả kho.',
  'SĐT và địa chỉ chỉ dùng để bán hàng và giao nhận.',
]

/**
 * @typedef {{ id: string, title: string, paragraphs?: string[], bullets?: string[], table?: { headers: string[], rows: string[][] } }} PolicySection
 * @type {PolicySection[]}
 */
export const STORE_POLICY_SECTIONS = [
  {
    id: POLICY_ANCHORS.intro,
    title: 'Phạm vi áp dụng',
    paragraphs: [
      'Chính sách này áp dụng khi bạn mua hàng trên website Hải sản Hòa Bình (Hải Phòng): đăng ký tài khoản, đặt hàng, đồng ý báo giá hoặc thanh toán cọc.',
      'Bằng việc tiếp tục đăng ký hoặc đặt hàng, bạn xác nhận đã đọc và đồng ý các điều khoản dưới đây.',
    ],
  },
  {
    id: POLICY_ANCHORS.order,
    title: 'Đặt hàng & báo giá',
    paragraphs: [
      'Giá trên báo giá có thời hạn hiệu lực ghi trên phiếu. Đồng ý báo giá nghĩa là tạo đơn theo nội dung đã chốt.',
      'Nếu kho đủ hàng, bạn thanh toán theo đơn. Nếu thiếu hàng hoặc đơn lớn (đặt trước), cửa hàng yêu cầu đặt cọc — xem mục Đặt cọc và Giao hàng.',
    ],
  },
  {
    id: POLICY_ANCHORS.delivery,
    title: 'Giao hàng & phí',
    paragraphs: [
      'Cửa hàng hỗ trợ giao trong phạm vi tối đa 150 km tính từ cửa hàng. Ngoài 150 km chúng tôi không nhận đơn giao.',
      'Người nhận có thể khác người đặt; cần số điện thoại liên lạc được khi giao. Hàng đông lạnh / tươi — giao xa có thể lâu hơn.',
    ],
    table: {
      headers: ['Khoảng cách', 'Cách giao', 'Ai trả phí ship', 'Bạn trả cho cửa hàng'],
      rows: [
        ['≤ 2 km', 'Cửa hàng giao', 'Freeship', 'Chỉ tiền hàng'],
        ['> 2 km và ≤ 30 km', 'Cửa hàng giao', 'Phí ship cửa hàng tính vào đơn', 'Tiền hàng + phí ship (một lần trên đơn)'],
        [
          '> 30 km và ≤ 150 km',
          'Gửi nhà xe',
          'Cửa hàng báo giá ship nhà xe; bạn trả thẳng nhà xe',
          'Chỉ tiền hàng (đơn web không thu ship nhà xe)',
        ],
        ['> 150 km', 'Không giao', '—', 'Không nhận đơn giao'],
      ],
    },
  },
  {
    id: POLICY_ANCHORS.deposit,
    title: 'Đặt cọc',
    paragraphs: [
      'Đặt cọc áp dụng khi đơn thuộc nhánh đặt trước: thiếu tồn so với số lượng đặt, hoặc đơn lớn (ví dụ từ khoảng 50 khay/dòng hoặc từ khoảng 5.000.000đ tiền hàng — ngưỡng kỹ thuật trên hệ thống có thể được Chủ chỉnh).',
      'Mức cọc mặc định là 30%. Cơ sở tính 30% phụ thuộc khoảng cách giao như bảng dưới. Hạn nộp cọc mặc định 24 giờ sau khi tạo đơn; quá hạn đơn có thể bị hủy — nếu chưa thu tiền thì bạn không mất tiền.',
      'Cọc thanh toán qua PayOS (hoặc kênh cửa hàng hỗ trợ). Sau khi cọc, cửa hàng chuẩn bị / sản xuất phần thiếu; bạn tất toán phần còn lại với cửa hàng theo đúng thành phần đơn.',
    ],
    table: {
      headers: ['Khoảng cách', 'Phí ship trên đơn cửa hàng', 'Bạn cọc'],
      rows: [
        ['≤ 2 km', '0 (freeship)', '30% tiền hàng'],
        ['> 2 km và ≤ 30 km', 'Ship cửa hàng cộng vào tổng đơn', '30% (tiền hàng + phí ship cửa hàng)'],
        [
          '> 30 km và ≤ 150 km',
          'Không thu ship trên đơn (ship nhà xe tách)',
          '30% tiền hàng (không tính tiền ship nhà xe)',
        ],
      ],
    },
  },
  {
    id: POLICY_ANCHORS.cancel,
    title: 'Hủy đơn, mất cọc, hoàn tiền',
    bullets: [
      'Chưa thanh toán / chưa cọc: có thể hủy theo trạng thái đơn cho phép — không mất tiền.',
      'Đã cọc — bạn hủy hoặc cửa hàng hủy theo yêu cầu của bạn: mất toàn bộ tiền cọc, hàng trả kho, không hoàn cọc.',
      'Đã thanh toán một phần hoặc đủ: nếu còn được hủy theo quy trình, tiền vào diện chờ hoàn theo cửa hàng.',
      'Đã chuẩn bị / xuất kho / đang giao: không hủy thẳng — xử lý đổi trả theo mục Đổi trả.',
      'Lỗi thuộc cửa hàng (không giao được do lỗi shop): liên hệ cửa hàng để được xử lý hoàn / đền theo từng trường hợp.',
      'Phí ship nhà xe (nếu bạn đã trả nhà xe) không thuộc khoản hoàn của cửa hàng.',
    ],
  },
  {
    id: POLICY_ANCHORS.payment,
    title: 'Thanh toán',
    paragraphs: [
      'Thanh toán qua PayOS hoặc kênh cửa hàng hỗ trợ. Giữ chỗ / link thanh toán có thời hạn; quá hạn hệ thống có thể giải phóng hàng giữ.',
      'Với vùng gửi nhà xe: đơn trên website chỉ thu tiền hàng (cọc / tất toán hàng). Tiền ship nhà xe bạn trả trực tiếp cho nhà xe.',
    ],
  },
  {
    id: POLICY_ANCHORS.returns,
    title: 'Đổi trả',
    bullets: [
      'Hàng lỗi do cửa hàng: đổi hoặc trả sau khi kiểm nhận.',
      'Từ chối nhận không lý do hợp lệ / sai địa chỉ do bạn: xử lý như giao thất bại; có thể phát sinh phí giao lại.',
    ],
  },
  {
    id: POLICY_ANCHORS.privacy,
    title: 'Bảo mật',
    paragraphs: [
      'Số điện thoại, địa chỉ và thông tin đơn hàng được dùng để bán hàng, giao nhận và hỗ trợ bạn.',
      'Chúng tôi không bán dữ liệu cho bên thứ ba ngoài đối tác vận hành cần thiết (ví dụ thanh toán, giao hàng).',
    ],
  },
  {
    id: POLICY_ANCHORS.contact,
    title: 'Liên hệ',
    paragraphs: [
      'Mọi thắc mắc về đơn hàng, cọc, giao hàng hoặc chính sách — vui lòng liên hệ cửa hàng qua trang Liên hệ trên website.',
    ],
  },
]

/** Tóm tắt 3 vùng cọc — dùng khi chưa biết khoảng cách */
export const DEPOSIT_ZONE_SUMMARY_BULLETS = [
  '≤ 2 km (freeship): cọc 30% tiền hàng.',
  '2–30 km: phí ship cửa hàng tính vào đơn; cọc 30% (tiền hàng + phí ship cửa hàng).',
  'Trên 30 km (≤ 150 km): cửa hàng báo giá ship nhà xe — bạn trả nhà xe; cọc 30% chỉ tiền hàng.',
]

export const DEPOSIT_CANCEL_SUMMARY_BULLETS = [
  'Hủy trước khi nộp cọc: không mất tiền (theo trạng thái cho phép).',
  'Đã cọc mà hủy theo yêu cầu khách: mất toàn bộ tiền cọc.',
  'Đã thanh toán đủ / một phần: xử lý hoàn theo quy trình cửa hàng (nếu còn được hủy).',
]
