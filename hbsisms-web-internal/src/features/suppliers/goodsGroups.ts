import { goodsGroupMeta, type GoodsGroup } from '@/shared/domain/enums';

/** Bỏ dấu, viết thường để so tên nguyên liệu. */
const fold = (s: string) => s.normalize('NFD').replace(/\p{M}+/gu, '').replace(/đ/gi, 'd').toLowerCase();
const SEAFOOD = /\b(muc|tom|ca|cua|ghe|bach tuoc|hai san|ngao|so|oc)\b/;
const SPICE = /(gia vi|muoi|duong|tieu|ot|toi|bot ngot|mam|sa te|spice)/;

/**
 * Nhóm hàng của một nguyên liệu, để biết nên lấy từ nhà cung cấp nhóm nào:
 * nguyên liệu cất ở Khu lạnh (mã khu bắt đầu LANH) hoặc tên là hải sản → Kho lạnh; tên có "khay" → Khay,
 * "túi" → Túi, gia vị (muối, đường, tiêu, ớt…) → Gia vị. Không đoán được (vd. màng bọc) → null, không cảnh báo.
 */
export function materialGoodsGroup(m: { name: string; storageLocationCode?: string | null }): GoodsGroup | null {
  if (m.storageLocationCode?.toUpperCase().startsWith('LANH')) return 'cold';
  const name = fold(m.name);
  if (name.includes('khay')) return 'tray';
  if (name.includes('tui')) return 'bag';
  if (SPICE.test(name)) return 'spice';
  if (SEAFOOD.test(name)) return 'cold';
  return null;
}

/** "Kho lạnh", "Khay"… */
export const goodsGroupLabel = (g: GoodsGroup) => goodsGroupMeta[g].label;
