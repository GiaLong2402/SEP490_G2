import { Plus, Trash2 } from 'lucide-react';
import type { VariantOption } from '@/features/products';
import { priceBasisMeta, sellUnitLabels, type SellUnit } from '@/shared/domain/enums';
import { formatThousands, money, num, parseThousands } from '@/shared/lib/format';
import { Button, IconButton, Input, Select, StatusChip, enumOptions } from '@/shared/ui';
import type { PricedLine, PricingLineInput } from '../types';

export interface EditableLine {
  key: number;
  variantId: number;
  unit: SellUnit;
  qty: string;
  manualPrice: string;
}

let lineKey = 1;
export const newLine = (variantId = 0, qty = '1'): EditableLine => ({ key: lineKey++, variantId, unit: 'pack', qty, manualPrice: '' });

/** Dòng đã đủ sản phẩm và số lượng hợp lệ, có thể gửi đi tính giá. */
export const isCompleteLine = (l: EditableLine) => l.variantId > 0 && Number.isInteger(Number(l.qty)) && Number(l.qty) > 0;

export const toPricingLines = (lines: EditableLine[]): PricingLineInput[] =>
  lines.map((l) => ({ variantId: l.variantId, unit: l.unit, qty: Number(l.qty), manualPrice: l.manualPrice === '' ? null : Number(l.manualPrice) }));

interface Props {
  lines: EditableLine[];
  onChange: (lines: EditableLine[]) => void;
  variants: VariantOption[];
  priced?: PricedLine[];
  showStock?: boolean;
  /** Khi đơn vị = thùng, hiện gợi ý quy đổi «≈ N khay» dưới ô số lượng. */
  showKhay?: boolean;
  /** Ẩn đơn giá / nguồn giá / thành tiền (vd. modal đáp ứng yêu cầu). */
  showPrice?: boolean;
  /** Ẩn nút Thêm dòng (vd. báo giá từ yêu cầu web). */
  allowAddLine?: boolean;
  /** Cho sửa đơn giá tay; false = chỉ hiện giá hệ thống. */
  priceEditable?: boolean;
  /** Khóa đơn vị = Khay (pack): ẩn cột Đơn vị, số lượng kèm nhãn «khay». */
  unitLockedToPack?: boolean;
  /** Cho đổi sản phẩm trên dòng; false = khóa (vd. báo giá từ yêu cầu web). */
  variantEditable?: boolean;
  /** Không cho sửa số lượng (vd. báo giá từ yêu cầu web số lượng lớn). */
  qtyEditable?: boolean;
  /** Ẩn nút xóa dòng. */
  allowRemoveLine?: boolean;
  /** Làm tròn đơn giá / thành tiền theo 1000 ₫ khi hiện giá hệ thống. */
  roundPriceToThousand?: boolean;
}

/** Làm tròn nửa lên về bội số 1000 ₫. */
export const roundToThousand = (n: number) => Math.round(n / 1000) * 1000;

/** Bảng dòng hàng dùng chung cho đơn và báo giá; giá luôn do máy chủ tính, trừ khi nhập tay. */
export function LineItemsEditor({
  lines,
  onChange,
  variants,
  priced,
  showStock = true,
  showKhay = true,
  showPrice = true,
  allowAddLine = true,
  priceEditable = true,
  unitLockedToPack = false,
  variantEditable = true,
  qtyEditable = true,
  allowRemoveLine = true,
  roundPriceToThousand = false,
}: Props) {
  const update = (key: number, patch: Partial<EditableLine>) =>
    onChange(lines.map((l) => (l.key === key ? { ...l, ...patch, ...(unitLockedToPack ? { unit: 'pack' as const } : {}) } : l)));
  const complete = lines.filter(isCompleteLine);
  /** Một cột số lượng: ô nhập + đơn vị (hoặc nhãn «khay» khi khóa pack). */
  return (
    <div>
      <div className="overflow-x-auto">
        <table className={`w-full text-small ${showPrice ? 'min-w-[720px]' : 'min-w-[420px]'}`}>
          <thead>
            <tr className="bg-thead text-left text-micro font-semibold uppercase tracking-wide text-ink-muted">
              <th className="h-[34px] min-w-[240px] px-3">Sản phẩm · quy cách</th>
              <th className={`px-2 ${unitLockedToPack ? 'w-[120px]' : 'w-[168px]'}`}>Số lượng</th>
              {showStock && <th className="w-[72px] px-2 text-right">Khả dụng</th>}
              {showStock && <th className="w-[64px] px-2 text-right">Thiếu</th>}
              {showPrice && <th className="w-[112px] px-2 text-right">Đơn giá</th>}
              {showPrice && <th className="w-[104px] px-2">Nguồn giá</th>}
              {showPrice && <th className="w-[112px] px-2 text-right">Thành tiền</th>}
              {allowRemoveLine && <th className="w-10" aria-label="Xóa" />}
            </tr>
          </thead>
          <tbody>
            {lines.map((line, index) => {
              // Bỏ qua kết quả cũ còn giữ lại trong lúc chờ máy chủ tính giá mới.
              const candidate = priced?.[complete.indexOf(line)];
              const row = candidate && candidate.variantId === line.variantId && candidate.unit === line.unit && candidate.qty === Number(line.qty) ? candidate : undefined;
              const short = showStock && row && row.shortfall > 0;
              const qtyInvalid = line.qty !== '' && (!Number.isInteger(Number(line.qty)) || Number(line.qty) <= 0);
              const variant = variants.find((v) => v.id === line.variantId);
              const qtyNum = Number(line.qty);
              const localKhay =
                variant && Number.isInteger(qtyNum) && qtyNum > 0
                  ? line.unit === 'case'
                    ? qtyNum * variant.packPerCase
                    : qtyNum
                  : null;
              const qtyKhay = row ? row.qtyKhay : localKhay;
              const showKhayHint = showKhay && line.unit === 'case' && qtyKhay != null;
              const displayUnit =
                row == null
                  ? null
                  : roundPriceToThousand
                    ? roundToThousand(row.unitPrice)
                    : row.unitPrice;
              const displayTotal =
                displayUnit != null && qtyKhay != null
                  ? displayUnit * qtyKhay
                  : row?.lineTotal ?? null;
              return (
                <tr key={line.key} className="border-t border-line align-middle">
                  <td className="px-3 py-1.5">
                    <Select
                      aria-label={`Sản phẩm dòng ${index + 1}`}
                      value={line.variantId || ''}
                      disabled={!variantEditable}
                      onChange={(e) => update(line.key, { variantId: Number(e.target.value), manualPrice: '' })}
                    >
                      <option value="">Chọn sản phẩm...</option>
                      {variants.map((v) => {
                        const stock =
                          typeof v.available === 'number'
                            ? v.available > 0
                              ? ` — Còn ${num(v.available)}`
                              : ' — Hết'
                            : '';
                        return (
                          <option key={v.id} value={v.id}>
                            {v.productName} · {v.packLabel}{stock}
                          </option>
                        );
                      })}
                    </Select>
                  </td>
                  <td className="px-2 py-1.5">
                    <div className="space-y-1">
                      <div
                        className={`flex h-10 items-stretch overflow-hidden rounded-md border border-line ${
                          qtyEditable || !unitLockedToPack ? 'bg-card focus-within:border-primary' : 'bg-rowalt'
                        }`}
                      >
                        <Input
                          aria-label={`Số lượng dòng ${index + 1}`}
                          aria-invalid={qtyInvalid || undefined}
                          type="number"
                          min={1}
                          step={1}
                          disabled={!qtyEditable}
                          className={`min-w-0 flex-1 rounded-none border-0 text-right shadow-none focus:ring-0 ${qtyInvalid ? 'text-red-fg' : ''}`}
                          value={line.qty}
                          onChange={(e) => update(line.key, { qty: e.target.value })}
                        />
                        {unitLockedToPack ? (
                          <span className="flex items-center border-l border-line bg-rowalt px-2.5 text-small text-ink-muted">
                            khay
                          </span>
                        ) : (
                          <Select
                            aria-label={`Đơn vị dòng ${index + 1}`}
                            value={line.unit}
                            className="w-[88px] shrink-0 rounded-none border-0 border-l border-line bg-rowalt shadow-none focus:ring-0"
                            onChange={(e) => update(line.key, { unit: e.target.value as SellUnit })}
                          >
                            {enumOptions(sellUnitLabels)}
                          </Select>
                        )}
                      </div>
                      {showKhayHint && (
                        <p className="text-right text-micro text-ink-faint tabular-nums">≈ {num(qtyKhay)} khay</p>
                      )}
                    </div>
                  </td>
                  {showStock && <td className={`num px-2 text-right ${short ? 'font-semibold text-red-fg' : ''}`}>{row ? num(row.available) : '—'}</td>}
                  {showStock && <td className={`num px-2 text-right ${short ? 'font-semibold text-red-fg' : ''}`}>{row ? num(row.shortfall) : '—'}</td>}
                  {showPrice && (
                    <td className="px-2">
                      {priceEditable ? (
                        <Input
                          aria-label={`Đơn giá dòng ${index + 1}, để trống để dùng giá hệ thống`}
                          type="text"
                          inputMode="numeric"
                          autoComplete="off"
                          className="text-right"
                          placeholder={row ? formatThousands(String(row.unitPrice)) : ''}
                          value={formatThousands(line.manualPrice)}
                          onChange={(e) => update(line.key, { manualPrice: parseThousands(e.target.value) })}
                        />
                      ) : (
                        <div className="space-y-0.5 text-right">
                          {row?.priceBasis === 'tier' && row.listUnitPrice != null && row.listUnitPrice > (displayUnit ?? 0) && (
                            <div className="text-small text-ink-faint line-through tabular-nums">{money(row.listUnitPrice)}</div>
                          )}
                          <Input
                            aria-label={`Đơn giá dòng ${index + 1}`}
                            className="text-right"
                            value={displayUnit != null ? formatThousands(String(displayUnit)) : ''}
                            placeholder="—"
                            disabled
                          />
                        </div>
                      )}
                    </td>
                  )}
                  {showPrice && (
                    <td className="px-2">
                      {row ? (
                        <div className="flex flex-col items-start gap-0.5">
                          <StatusChip meta={priceBasisMeta} value={row.priceBasis} />
                          {row.priceBasis === 'tier' && row.discountPercent != null && Number(row.discountPercent) > 0 && (
                            <span className="text-small font-medium text-blue-fg">−{Number(row.discountPercent)}%</span>
                          )}
                        </div>
                      ) : (
                        '—'
                      )}
                    </td>
                  )}
                  {showPrice && <td className="num px-2 text-right font-medium">{displayTotal != null ? money(displayTotal) : '—'}</td>}
                  {allowRemoveLine && (
                    <td className="pr-1.5">
                      <IconButton label={`Xóa dòng ${index + 1}`} disabled={lines.length === 1} onClick={() => onChange(lines.filter((l) => l.key !== line.key))}>
                        <Trash2 size={14} />
                      </IconButton>
                    </td>
                  )}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      {allowAddLine && (
        <div className="border-t border-line p-3">
          <Button icon={<Plus size={14} />} onClick={() => onChange([...lines, newLine()])}>
            Thêm dòng
          </Button>
        </div>
      )}
    </div>
  );
}
