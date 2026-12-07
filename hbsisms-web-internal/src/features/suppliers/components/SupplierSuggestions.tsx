import { Lightbulb } from 'lucide-react';
import { money, num } from '@/shared/lib/format';
import { InfoTip } from '@/shared/ui';
import { useSupplierSuggestions } from '../hooks';
import type { SupplierSuggestionItem, SupplierSuggestions as Suggestions } from '../types';

const SHOWN = 3;
const pct = (rate: number) => `${Math.round(rate * 100)}%`;

/** Lý do ngắn, lời thường: "Luôn đúng hẹn · đắt hơn 10%". */
function reasons(s: SupplierSuggestionItem) {
  if (s.status === 'insufficient') return [`Chưa đủ dữ liệu (mới mua ${num(s.receiptCount)} lần)`];
  const out: string[] = [];
  if (s.onTimeRate !== null) {
    if (s.status === 'often_late') out.push(`Hay giao trễ (đúng hẹn ${pct(s.onTimeRate)})`);
    else out.push(s.onTimeRate >= 0.995 ? 'Luôn đúng hẹn' : `Đúng hẹn ${pct(s.onTimeRate)}`);
  }
  out.push(s.priceVsCheapest < 0.005 ? 'Rẻ nhất' : `Đắt hơn ${pct(s.priceVsCheapest)}`);
  if (s.fillRate !== null && s.fillRate < 0.995) out.push(`Giao đủ ${pct(s.fillRate)}`);
  return out;
}

function HowScored({ data }: { data: Suggestions }) {
  return (
    <InfoTip label="Cách tính điểm gợi ý">
      <span className="block">Điểm tối đa 100, tính trên mọi phiếu đã nhập kho:</span>
      <span className="block">• Đúng hẹn: {num(data.onTimeWeight)} điểm × tỷ lệ giao không trễ của nhà cung cấp.</span>
      <span className="block">• Giá: {num(data.priceWeight)} điểm × (giá rẻ nhất ÷ giá bình quân của nhà cung cấp cho món này).</span>
      <span className="block">• Giao đủ: {num(data.fillWeight)} điểm × tỷ lệ giao đủ số lượng.</span>
      <span className="block">Mua món này dưới {num(data.minReceipts)} lần: chưa đủ dữ liệu, không xếp hạng. Đúng hẹn dưới {pct(data.lateThreshold)}: xếp sau.</span>
      <span className="block">Chỉ là gợi ý, bạn vẫn tự chọn nhà cung cấp.</span>
    </InfoTip>
  );
}

/**
 * Gợi ý 2-3 nhà cung cấp cho nguyên liệu vừa chọn trên phiếu nhập. Bấm "Dùng NCC này" để chọn cho khung.
 */
export function SupplierSuggestions({
  rawMaterialId,
  materialName,
  selectedSupplierId,
  onPick,
  unitLabel,
}: {
  rawMaterialId: number;
  materialName: string;
  selectedSupplierId: string;
  onPick: (supplierId: string) => void;
  unitLabel: (unit: string) => string;
}) {
  const { data, isLoading, error } = useSupplierSuggestions(rawMaterialId);
  if (isLoading || error || !data) return null;
  const shown = data.items.slice(0, SHOWN);
  return (
    <div className="rounded-md border border-line bg-rowalt/60 px-3 py-2">
      <div className="mb-1 flex items-center gap-1.5 text-small text-ink-muted">
        <Lightbulb size={13} className="text-amber-fg" aria-hidden />
        <span>Gợi ý nhà cung cấp cho <span className="font-medium text-ink">{materialName.toLowerCase()}</span></span>
        {shown.length > 0 && <HowScored data={data} />}
      </div>
      {shown.length === 0 ? (
        <p className="text-small text-ink-faint">Chưa nhập món này từ nhà cung cấp nào nên chưa có gợi ý.</p>
      ) : (
        <ul className="divide-y divide-line/70">
          {shown.map((s, i) => {
            const picked = selectedSupplierId === String(s.supplierId);
            const late = s.status === 'often_late';
            return (
              <li key={s.supplierId} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-1.5">
                <span
                  className={`flex h-5 w-5 shrink-0 items-center justify-center rounded-full text-micro font-semibold ${
                    s.status === 'ranked' && i === 0 ? 'bg-primary text-white' : 'bg-line text-ink-muted'
                  }`}
                  aria-hidden
                >
                  {s.status === 'insufficient' ? '–' : i + 1}
                </span>
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-baseline gap-x-2">
                    <span className="font-medium text-ink">{s.supplierName}</span>
                    <span className="text-small tabular-nums text-ink-muted">
                      ~{money(s.avgPrice)}/{unitLabel(s.unit)}
                    </span>
                  </div>
                  <div className={`text-small ${late ? 'text-red-fg' : s.status === 'insufficient' ? 'text-ink-faint' : 'text-ink-muted'}`}>
                    {reasons(s).join(' · ')}
                  </div>
                </div>
                {s.score !== null && (
                  <span className="text-small tabular-nums text-ink-muted" title="Điểm gợi ý trên 100">
                    {num(s.score)} điểm
                  </span>
                )}
                {picked ? (
                  <span className="rounded-full bg-green-bg px-2 py-0.5 text-micro font-semibold text-green-fg">Đang chọn</span>
                ) : (
                  <button
                    type="button"
                    className="rounded px-1.5 py-0.5 text-small font-medium text-primary hover:bg-primary-soft hover:text-primary-hover"
                    onClick={() => onPick(String(s.supplierId))}
                  >
                    Dùng NCC này
                  </button>
                )}
              </li>
            );
          })}
        </ul>
      )}
      {data.items.length > SHOWN && (
        <p className="mt-1 text-small text-ink-faint">Còn {num(data.items.length - SHOWN)} nhà cung cấp khác từng bán món này.</p>
      )}
    </div>
  );
}
