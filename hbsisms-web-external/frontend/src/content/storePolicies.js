/**
 * Chính sách cửa hàng Hòa Bình — khung chữ + builder từ snapshot admin
 * (GET /storefront/policy-settings). Fallback khớp AppConfigService defaults.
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

/** Fallback khi API lỗi / chưa tải — khớp AppConfigService defaults. */
export const DEFAULT_POLICY_SETTINGS = {
  alwaysFreeShipMaxKm: 3,
  freeShipMaxKm: 8,
  freeShipThreshold: 500_000,
  busHandoffKm: 30,
  maxDeliveryKm: 150,
  busFeeNotice: 'Thường khoảng 40.000 – 70.000đ, bạn trả trực tiếp cho nhà xe khi nhận hàng.',
  depositPercent: 30,
  depositPaymentHours: 24,
  largeOrderQtyThreshold: 50,
  largeOrderValueThreshold: 5_000_000,
  deliveryFailRefundPercent: 70,
  feeBands: [],
  storeName: 'Hải sản Hòa Bình',
  storeAddress: 'Hải Phòng',
  /** null = admin chưa cấu hình */
  storePhone: null,
  /** null = không hiển thị */
  storeOpeningHours: '7:00 – 20:00 hằng ngày',
}

function n(v, fallback) {
  const x = Number(v)
  return Number.isFinite(x) ? x : fallback
}

function text(v) {
  const s = v == null ? '' : String(v).trim()
  return s || null
}

/** "0901 234 567" → "tel:0901234567"; không có số → null. */
export function storePhoneHref(phone) {
  const digits = String(phone || '').replace(/[^\d+]/g, '')
  return digits ? `tel:${digits}` : null
}

/** Chuẩn hoá response API → object dùng build (có default). */
export function normalizePolicySettings(raw) {
  const d = DEFAULT_POLICY_SETTINGS
  if (!raw || typeof raw !== 'object') return { ...d, feeBands: [] }
  return {
    alwaysFreeShipMaxKm: n(raw.alwaysFreeShipMaxKm, d.alwaysFreeShipMaxKm),
    freeShipMaxKm: n(raw.freeShipMaxKm, d.freeShipMaxKm),
    freeShipThreshold: n(raw.freeShipThreshold, d.freeShipThreshold),
    busHandoffKm: n(raw.busHandoffKm, d.busHandoffKm),
    maxDeliveryKm: raw.maxDeliveryKm == null ? d.maxDeliveryKm : n(raw.maxDeliveryKm, d.maxDeliveryKm),
    busFeeNotice: (raw.busFeeNotice && String(raw.busFeeNotice).trim()) || d.busFeeNotice,
    depositPercent: n(raw.depositPercent, d.depositPercent),
    depositPaymentHours: n(raw.depositPaymentHours, d.depositPaymentHours),
    largeOrderQtyThreshold: n(raw.largeOrderQtyThreshold, d.largeOrderQtyThreshold),
    largeOrderValueThreshold: n(raw.largeOrderValueThreshold, d.largeOrderValueThreshold),
    deliveryFailRefundPercent: n(raw.deliveryFailRefundPercent, d.deliveryFailRefundPercent),
    feeBands: Array.isArray(raw.feeBands) ? raw.feeBands : [],
    storeName: text(raw.storeName) || d.storeName,
    storeAddress: text(raw.storeAddress) || d.storeAddress,
    storePhone: text(raw.storePhone),
    storeOpeningHours: 'storeOpeningHours' in raw ? text(raw.storeOpeningHours) : d.storeOpeningHours,
  }
}

function money(amount) {
  if (amount == null || Number.isNaN(Number(amount))) return '—'
  return `${Number(amount).toLocaleString('vi-VN')}đ`
}

function handlerLabel(handler) {
  const h = String(handler || '').toUpperCase()
  if (h === 'BUS') return 'Nhà xe'
  return 'Nhân viên'
}

/**
 * @param {ReturnType<typeof normalizePolicySettings>} s
 * @returns {string[]}
 */
export function buildRegisterSummary(s = DEFAULT_POLICY_SETTINGS) {
  const free = s.alwaysFreeShipMaxKm
  const bus = s.busHandoffKm
  const max = s.maxDeliveryKm
  const pct = s.depositPercent
  return [
    `Giao hàng theo km: ≤${free}km freeship; ${free}–${bus}km phí ship cửa hàng tính vào đơn; trên ${bus}km gửi nhà xe (bạn trả nhà xe); trên ${max}km không giao.`,
    `Đơn đặt trước / thiếu hàng: cọc ${pct}% theo vùng (≤${free}km: tiền hàng; ${free}–${bus}km: hàng + ship shop; nhà xe: chỉ tiền hàng).`,
    'Đã cọc: hủy trước khi duyệt lệnh SX → hoàn cọc; sau khi duyệt SX → mất cọc.',
    'SĐT và địa chỉ chỉ dùng để bán hàng và giao nhận.',
  ]
}

/**
 * @param {ReturnType<typeof normalizePolicySettings>} s
 * @returns {string[]}
 */
export function buildDepositZoneBullets(s = DEFAULT_POLICY_SETTINGS) {
  const free = s.alwaysFreeShipMaxKm
  const bus = s.busHandoffKm
  const max = s.maxDeliveryKm
  const pct = s.depositPercent
  return [
    `≤ ${free} km (freeship): cọc ${pct}% tiền hàng.`,
    `${free}–${bus} km: phí ship cửa hàng tính vào đơn; cọc ${pct}% (tiền hàng + phí ship cửa hàng).`,
    `Trên ${bus} km (≤ ${max} km): cửa hàng báo giá ship nhà xe — bạn trả nhà xe; cọc ${pct}% chỉ tiền hàng.`,
  ]
}

export const DEPOSIT_CANCEL_SUMMARY_BULLETS = [
  'Hủy trước khi nộp cọc: không mất tiền (theo trạng thái cho phép).',
  'Đã cọc — lệnh sản xuất chưa duyệt: hủy được, cửa hàng hoàn tiền cọc theo quy trình.',
  'Đã cọc — lệnh sản xuất đã duyệt (hoặc đang tất toán): hủy được nhưng mất toàn bộ tiền cọc.',
  'Đã thanh toán đủ / một phần: xử lý hoàn theo quy trình cửa hàng (nếu còn được hủy).',
]

/** @deprecated Dùng buildRegisterSummary(settings) */
export const POLICY_REGISTER_SUMMARY = buildRegisterSummary(DEFAULT_POLICY_SETTINGS)

/** @deprecated Dùng buildDepositZoneBullets(settings) */
export const DEPOSIT_ZONE_SUMMARY_BULLETS = buildDepositZoneBullets(DEFAULT_POLICY_SETTINGS)

/**
 * Các bậc phí giao hàng công khai (dùng chung: bảng giá trang Chính sách + bảng phí ở trang Thanh toán).
 * Dòng freeship 0→alwaysFreeKm lấy từ «Miễn phí gần (luôn)» admin, không nằm trong bảng phí DB.
 * @param {ReturnType<typeof normalizePolicySettings>} s
 * @returns {{ fromKm: number, toKm: number | null, fee: number, feeLabel: string, handlerLabel: string, isBus: boolean, isFree: boolean, note: string }[]}
 */
export function buildFeeBands(s = DEFAULT_POLICY_SETTINGS) {
  const free = s.alwaysFreeShipMaxKm
  const bands = []
  if (free > 0) {
    bands.push({
      fromKm: 0,
      toKm: free,
      fee: 0,
      feeLabel: 'Freeship (0đ)',
      handlerLabel: 'Nhân viên',
      isBus: false,
      isFree: true,
      note: 'Miễn phí giao gần — Khách Hàng chỉ thanh toán tiền hàng',
    })
  }
  for (const b of s.feeBands) {
    const fromRaw = Number(b.fromKm)
    const toRaw = b.toKm == null || b.toKm === '' ? null : Number(b.toKm)
    // Không chồng lên dòng freeship: bậc 0–8 hiện thành 2–8 khi miễn phí gần = 2 km.
    const fromKm = free > 0 && Number.isFinite(fromRaw) && fromRaw < free ? free : fromRaw
    if (toRaw != null && Number.isFinite(fromKm) && fromKm >= toRaw) continue
    const feeNum = Number(b.fee)
    const isBus = String(b.handler || '').toUpperCase() === 'BUS' || Boolean(b.customerPaysCarrier)
    const feeLabel = isBus
      ? feeNum > 0
        ? `${money(feeNum)} (trả nhà xe ngoài)`
        : 'Báo giá nhà xe (trả ngoài)'
      : money(feeNum)
    const note = isBus
      ? 'Đơn giao xa — cửa hàng sẽ báo giá cước xe khách; Khách Hàng chỉ thanh toán tiền hàng, còn phí Ship sẽ thanh toán với nhà xe khi nhận hàng'
      : b.note?.trim() ||
        'Tiền hàng + phí ship — Khách Hàng thanh toán chung luôn vào đơn hàng'
    bands.push({
      fromKm: Number.isFinite(fromKm) ? fromKm : 0,
      toKm: toRaw == null || !Number.isFinite(toRaw) ? null : toRaw,
      fee: Number.isFinite(feeNum) ? feeNum : 0,
      feeLabel,
      handlerLabel: handlerLabel(b.handler),
      isBus,
      isFree: false,
      note,
    })
  }
  return bands
}

/**
 * @typedef {{ headers: string[], rows: string[][], caption?: string }} PolicyTable
 * @typedef {{ id: string, title: string, paragraphs?: string[], bullets?: string[], table?: PolicyTable, tables?: PolicyTable[] }} PolicySection
 * @param {ReturnType<typeof normalizePolicySettings>} s
 * @returns {PolicySection[]}
 */
export function buildStorePolicySections(s = DEFAULT_POLICY_SETTINGS) {
  const free = s.alwaysFreeShipMaxKm
  const bus = s.busHandoffKm
  const max = s.maxDeliveryKm
  const pct = s.depositPercent
  const hours = s.depositPaymentHours
  const failRefundPct = s.deliveryFailRefundPercent
  const freeRadius = s.freeShipMaxKm
  const freeThreshold = s.freeShipThreshold

  /** @type {PolicyTable[]} */
  const deliveryTables = []

  const feeRows = buildFeeBands(s).map((band) => [
    String(band.fromKm),
    band.toKm == null ? '—' : String(band.toKm),
    band.feeLabel,
    band.handlerLabel,
    band.note,
  ])
  if (feeRows.length > 0) {
    deliveryTables.push({
      caption: 'Bảng Giá',
      headers: ['Từ km', 'Đến km', 'Phí / cước tham chiếu', 'Người giao', 'Ghi chú'],
      rows: feeRows,
    })
  }

  /** @type {PolicySection[]} */
  return [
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
        'Nếu kho đủ hàng, bạn thanh toán đủ 100% qua website (giỏ hàng / PayOS). Nếu muốn đặt nhiều hơn tồn kho hiện có, dùng «Đặt số lượng lớn vượt tồn» — cửa hàng báo giá và yêu cầu đặt cọc (đặt trước).',
      ],
    },
    {
      id: POLICY_ANCHORS.delivery,
      title: 'Giao hàng & phí',
      paragraphs: [
        `Cửa hàng hỗ trợ giao trong phạm vi tối đa ${max} km tính từ cửa hàng. Ngoài ${max} km chúng tôi không nhận đơn giao.`,
        'Người nhận có thể khác người đặt; cần số điện thoại liên lạc được khi giao. Hàng đông lạnh / tươi — giao xa có thể lâu hơn.',
        `Miễn phí gần (luôn): đơn ≤ ${free} km luôn freeship. Trong bán kính ${freeRadius} km, đơn từ ${money(freeThreshold)} cũng được miễn phí ship (sau khi xét bảng phí).`,
        'Sau khi cửa hàng giao đủ, bạn nên mở đơn và bấm **Đã nhận hàng**. Nếu sau 24 giờ kể từ lúc giao đủ mà chưa xác nhận, hệ thống tự coi đơn đã hoàn tất cho cả hai bên.',
      ],
      tables: deliveryTables,
    },
    {
      id: POLICY_ANCHORS.deposit,
      title: 'Đặt cọc',
      paragraphs: [
        'Đặt cọc áp dụng khi đơn thuộc nhánh đặt trước: số lượng đặt vượt tồn kho (yêu cầu «Đặt số lượng lớn vượt tồn» → báo giá → đơn đặt trước). Mua trong phạm vi tồn kho qua website không bị chặn theo ngưỡng số lượng/giá trị và thanh toán đủ 100%.',
        `Mức cọc mặc định là ${pct}%. Cơ sở tính ${pct}% phụ thuộc khoảng cách giao như bảng dưới. Hạn nộp cọc mặc định ${hours}h sau khi tạo đơn; quá hạn đơn có thể bị hủy — nếu chưa thu tiền thì bạn không mất tiền.`,
        'Cọc thanh toán qua PayOS (hoặc kênh cửa hàng hỗ trợ). Sau khi cọc, cửa hàng sẽ chuẩn bị hàng; bạn tất toán phần còn lại với cửa hàng theo đúng thành phần đơn.',
      ],
      table: {
        headers: ['Khoảng cách', 'Phí ship trên đơn cửa hàng', 'Bạn cọc'],
        rows: [
          [`≤ ${free} km`, '0 (freeship)', `${pct}% tiền hàng`],
          [
            `> ${free} km và ≤ ${bus} km`,
            'Ship cửa hàng cộng vào tổng đơn',
            `${pct}% (tiền hàng + phí ship cửa hàng)`,
          ],
          [
            `> ${bus} km và ≤ ${max} km`,
            'Không thu ship trên đơn (ship nhà xe tách)',
            `${pct}% tiền hàng (không tính tiền ship nhà xe)`,
          ],
        ],
      },
    },
    {
      id: POLICY_ANCHORS.cancel,
      title: 'Hủy đơn, mất cọc, hoàn tiền',
      bullets: [
        'Chưa thanh toán / chưa cọc: có thể hủy theo trạng thái đơn cho phép — không mất tiền.',
        'Đã cọc và lệnh sản xuất chưa được duyệt: bạn có thể hủy; cửa hàng hoàn tiền cọc theo quy trình (không hoàn tự động qua PayOS).',
        'Đã cọc và lệnh sản xuất đã được duyệt, hoặc đơn đã tới bước tất toán: bạn vẫn có thể hủy nhưng mất toàn bộ tiền cọc; hàng trả kho.',
        'Khi hàng đã sẵn sàng, bạn cần tất toán phần còn lại trước hạn ghi trong thông báo (mặc định 3 ngày, được nhắc trước 24 giờ). Quá hạn đơn tự hủy và không hoàn cọc.',
        'Đã thanh toán một phần hoặc đủ: nếu còn được hủy theo quy trình, tiền vào diện chờ hoàn theo cửa hàng.',
        'Đã chuẩn bị giao / xuất kho / đang giao: không hủy thẳng trên website — xử lý đổi trả theo mục Đổi trả.',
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
        `Giao thất bại do bạn (từ chối nhận, sai địa chỉ, không liên lạc được…) sau khi hàng đã được gửi đi — cửa hàng tự giao hoặc gửi nhà xe: cửa hàng hoàn ${failRefundPct}% tiền hàng. Phí ship nhà xe không thuộc khoản hoàn.`,
        'Giao thất bại do lỗi cửa hàng: hoàn đủ tiền đã thanh toán.',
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
        'Mọi thắc mắc về đơn hàng, cọc, giao hàng hoặc chính sách — vui lòng liên hệ cửa hàng.',
        `Địa chỉ: ${s.storeAddress}.`,
        ...(s.storePhone ? [`Điện thoại: ${s.storePhone}.`] : []),
        ...(s.storeOpeningHours ? [`Giờ mở cửa: ${s.storeOpeningHours}.`] : []),
      ],
    },
  ]
}

/** @deprecated Dùng buildStorePolicySections(settings) */
export const STORE_POLICY_SECTIONS = buildStorePolicySections(DEFAULT_POLICY_SETTINGS)
