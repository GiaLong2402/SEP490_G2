/** Mức lệch số lượng cho phép (%) theo nhóm hàng, Admin chỉnh ở màn Cấu hình. */
export interface QtyTolerance { cold: number; spice: number; tray: number; bag: number }

/** Số ngày hạn sử dụng tối thiểu phải còn lúc hàng về, theo nhóm hàng; khay và túi không xét. */
export interface MinShelfLife { cold: number; spice: number }

/** Quy định nhập kho nguyên liệu đang cấu hình. */
export interface ReceivingRules { qtyTolerance: QtyTolerance; maxLateDays: number; minShelfLife: MinShelfLife }

const TOLERANCE_GROUPS: [keyof QtyTolerance, string][] = [['cold', 'hải sản'], ['spice', 'gia vị'], ['tray', 'khay'], ['bag', 'túi']];
const capitalize = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);
const joinNames = (names: string[]) => (names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} và ${names.at(-1)}`);
const exactGroups = (t: QtyTolerance) => joinNames(TOLERANCE_GROUPS.filter(([key]) => t[key] === 0).map(([, name]) => name));
const looseGroups = (t: QtyTolerance) => TOLERANCE_GROUPS.filter(([key]) => t[key] > 0);

/** Từng dòng quy định: "Hải sản: được lệch 2%.", "Khay và túi: phải đúng số lượng đặt." */
export function qtyToleranceRules(t: QtyTolerance) {
  const exact = exactGroups(t);
  return [
    ...looseGroups(t).map(([key, name]) => `${capitalize(name)}: được lệch ${t[key]}%.`),
    ...(exact ? [`${capitalize(exact)}: phải đúng số lượng đặt.`] : []),
  ];
}

/** Gộp một câu: "Được lệch số lượng: hải sản 2%, gia vị 1%; khay và túi phải giao đúng số đặt." */
function qtyToleranceSentence(t: QtyTolerance) {
  const exact = exactGroups(t);
  const loose = looseGroups(t).map(([key, name]) => `${name} ${t[key]}%`).join(', ');
  const mustMatch = exact && `${exact} phải giao đúng số đặt`;
  return `${loose ? `Được lệch số lượng: ${loose}${mustMatch && `; ${mustMatch}`}` : capitalize(mustMatch)}.`;
}

/** "Hải sản giao tới phải còn hạn sử dụng ít nhất 5 ngày, gia vị 30 ngày."; mức 0 ngày thì bỏ qua. */
function minShelfLifeRules({ cold, spice }: MinShelfLife) {
  if (cold > 0) return [`Hải sản giao tới phải còn hạn sử dụng ít nhất ${cold} ngày${spice > 0 ? `, gia vị ${spice} ngày` : ''}.`];
  return spice > 0 ? [`Gia vị giao tới phải còn hạn sử dụng ít nhất ${spice} ngày.`] : [];
}

/** Quy định giao hàng của nhà cung cấp (chỉ hiển thị; riêng hạn sử dụng dưới mức tối thiểu thì không nhập kho được). */
export const supplierDeliveryPolicy = ({ qtyTolerance, maxLateDays, minShelfLife }: ReceivingRules) => [
  ...(maxLateDays > 0
    ? [
        `Nhà cung cấp phải giao đúng ngày hẹn, trễ tối đa ${maxLateDays} ngày.`,
        `Trễ quá ${maxLateDays} ngày so với ngày hẹn, cửa hàng sẽ hủy đơn đặt hàng.`,
      ]
    : ['Nhà cung cấp phải giao đúng ngày hẹn, không được trễ.', 'Trễ hẹn thì cửa hàng sẽ hủy đơn đặt hàng.']),
  qtyToleranceSentence(qtyTolerance),
  ...minShelfLifeRules(minShelfLife),
];

/** Chỉ bật khi test: cho chọn ngày hẹn giao đã qua (bật cả allow-past-due-date ở application.yml của API). */
export const ALLOW_PAST_DUE_DATE: boolean = false;

/** Chỉ bật khi test: cho chọn ngày hàng về trước ngày lập phiếu (bật cả allow-delivered-before-created ở application.yml của API). */
export const ALLOW_DELIVERED_BEFORE_CREATED: boolean = false;

/** Số ngày nên hẹn giao trước ngày cần hàng (gợi ý trên form lập phiếu nhập). */
export const EXPECTED_DATE_LEAD_DAYS = 2;
