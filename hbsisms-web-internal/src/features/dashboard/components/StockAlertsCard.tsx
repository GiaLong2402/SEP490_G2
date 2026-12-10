import type { ReactNode } from 'react';
import { ChevronRight, CircleCheck, Clock, Package, PackageMinus, TriangleAlert } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useUnitLabel } from '@/features/receipts';
import { num } from '@/shared/lib/format';
import { Card, Chip } from '@/shared/ui';
import type { DashboardSummary, DashboardTasks } from '../types';

const PREVIEW = 2;
const qty = (v: number) => v.toLocaleString('vi-VN', { maximumFractionDigits: 2 });

function SummaryLink({
  to,
  label,
  count,
  tone,
}: {
  to: string;
  label: string;
  count: number;
  tone: 'red' | 'amber' | 'green';
}) {
  return (
    <Link
      to={to}
      className="flex min-w-0 flex-col rounded-md border border-line bg-canvas/50 px-2.5 py-2 transition hover:border-primary/35 hover:bg-rowalt"
    >
      <span className="truncate text-micro text-ink-faint">{label}</span>
      <span
        className={`mt-0.5 text-[18px] font-semibold tabular-nums leading-none ${
          tone === 'red' ? 'text-red-fg' : tone === 'amber' ? 'text-amber-fg' : 'text-ink'
        }`}
      >
        {num(count)}
      </span>
    </Link>
  );
}

function Section({
  icon,
  title,
  count,
  link,
  children,
}: {
  icon: ReactNode;
  title: string;
  count: number;
  link: string;
  children: ReactNode;
}) {
  if (count === 0) return null;
  return (
    <section className="border-t border-line px-3 py-2.5">
      <div className="mb-1.5 flex items-center gap-2">
        <span className="shrink-0 text-ink-faint" aria-hidden>
          {icon}
        </span>
        <span className="min-w-0 flex-1 truncate text-small font-semibold leading-5 text-ink">{title}</span>
        <Chip tone="red">{num(count)}</Chip>
        <Link
          to={link}
          className="flex shrink-0 items-center whitespace-nowrap text-small text-primary hover:underline"
        >
          Xem
          <ChevronRight size={14} aria-hidden />
        </Link>
      </div>
      {children}
    </section>
  );
}

function More({ count, what, to }: { count: number; what: string; to: string }) {
  if (count <= 0) return null;
  return (
    <Link to={to} className="mt-1 block text-small text-ink-muted hover:text-primary">
      + {num(count)} {what} khác
    </Link>
  );
}

function ShortRow({
  to,
  name,
  sub,
  have,
  need,
  unit,
}: {
  to: string;
  name: string;
  sub: string;
  have: number;
  need: number;
  unit: string;
}) {
  const missing = Math.max(0, need - have);
  const critical = have <= 0 || (need > 0 && have / need < 0.25);
  return (
    <li>
      <Link to={to} className="-mx-1 flex items-center gap-2 rounded px-1 py-1.5 hover:bg-rowalt">
        <span className="min-w-0 flex-1">
          <span className="block truncate text-small font-medium leading-5 text-ink">{name}</span>
          <span className="block truncate text-micro leading-4 text-ink-faint">
            {sub}
            {sub ? ' · ' : ''}
            <span className="tabular-nums">
              {qty(have)} / {qty(need)} {unit}
            </span>
          </span>
        </span>
        <Chip tone={critical ? 'red' : 'amber'}>
          {have <= 0 ? 'Hết' : `Thiếu ${qty(missing)}`}
        </Chip>
      </Link>
    </li>
  );
}

/**
 * Cảnh báo kho: 4 ô đếm → chỉ bung chi tiết nhóm đang lệch.
 */
export function StockAlertsCard({
  inventory,
  lowStock,
}: {
  inventory: NonNullable<DashboardSummary['inventory']>;
  lowStock: DashboardTasks['lowStock'];
}) {
  const unitLabel = useUnitLabel();
  const nearCount = inventory.nearExpiryLots ?? inventory.nearExpiry.length;
  const expired = inventory.expiredLots ?? 0;
  const finished = lowStock?.finished ?? inventory.lowStock;
  const raw = lowStock?.raw ?? [];
  const total = nearCount + expired + finished.length + raw.length;
  const hsdCount = nearCount + expired;
  const nearShown = inventory.nearExpiry.slice(0, PREVIEW);
  const allClear = total === 0;

  return (
    <Card
      title="Cảnh báo kho"
      flush
      actions={total > 0 ? <Chip tone="red">{num(total)}</Chip> : <Chip tone="green">Ổn</Chip>}
    >
      <div className="grid grid-cols-2 gap-1.5 px-3 py-2.5 sm:grid-cols-4">
        <SummaryLink
          to="/inventory?tab=expiry"
          label="Hết hạn"
          count={expired}
          tone={expired > 0 ? 'red' : 'green'}
        />
        <SummaryLink
          to="/inventory?tab=expiry"
          label="Sắp HSD"
          count={nearCount}
          tone={nearCount > 0 ? 'amber' : 'green'}
        />
        <SummaryLink
          to="/receipts?tab=raw"
          label="NVL thấp"
          count={raw.length}
          tone={raw.length > 0 ? 'red' : 'green'}
        />
        <SummaryLink
          to="/inventory"
          label="TP thấp"
          count={finished.length}
          tone={finished.length > 0 ? 'red' : 'green'}
        />
      </div>

      {allClear ? (
        <div className="flex items-center justify-center gap-2 border-t border-line px-3 py-4 text-small text-ink-muted">
          <CircleCheck size={16} className="text-green-fg" aria-hidden />
          Kho ổn — không cảnh báo
        </div>
      ) : (
        <>
          <Section icon={<Clock size={14} />} title="Hạn sử dụng" count={hsdCount} link="/inventory?tab=expiry">
            {expired > 0 && (
              <Link
                to="/inventory?tab=expiry"
                className="mb-1.5 flex items-center gap-2 rounded-md bg-red-bg px-2 py-1.5 text-small font-medium text-red-fg hover:opacity-90"
              >
                <TriangleAlert size={14} className="shrink-0" aria-hidden />
                <span className="min-w-0 flex-1">{num(expired)} lô hết hạn, chưa tiêu hủy</span>
                <ChevronRight size={14} className="shrink-0" aria-hidden />
              </Link>
            )}
            {nearShown.length > 0 && (
              <ul>
                {nearShown.map((l) => (
                  <li key={l.lotCode}>
                    <Link
                      to="/inventory?tab=expiry"
                      className="-mx-1 flex items-center gap-2 rounded px-1 py-1.5 hover:bg-rowalt"
                    >
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-small font-medium leading-5 text-ink">
                          {l.productName}
                        </span>
                        <span className="block truncate text-micro leading-4 text-ink-faint">
                          {l.lotCode} · {num(l.qty)} khay
                        </span>
                      </span>
                      <Chip tone={l.daysLeft <= 1 ? 'red' : 'amber'}>
                        {l.daysLeft < 0
                          ? `Quá ${-l.daysLeft}n`
                          : l.daysLeft === 0
                            ? 'Hôm nay'
                            : `${l.daysLeft}n`}
                      </Chip>
                    </Link>
                  </li>
                ))}
              </ul>
            )}
            <More count={nearCount - nearShown.length} what="lô sắp hết hạn" to="/inventory?tab=expiry" />
          </Section>

          {lowStock && (
            <Section
              icon={<PackageMinus size={14} />}
              title="NVL tồn thấp"
              count={raw.length}
              link="/receipts?tab=raw"
            >
              <ul>
                {raw.slice(0, PREVIEW).map((m) => (
                  <ShortRow
                    key={m.id}
                    to="/receipts?tab=raw"
                    name={m.name}
                    sub={[m.code, m.locationCode].filter(Boolean).join(' · ')}
                    have={m.qtyOnHand}
                    need={m.reorderLevel}
                    unit={unitLabel(m.unit)}
                  />
                ))}
              </ul>
              <More count={raw.length - PREVIEW} what="nguyên liệu" to="/receipts?tab=raw" />
            </Section>
          )}

          <Section icon={<Package size={14} />} title="TP tồn thấp" count={finished.length} link="/inventory">
            <ul>
              {finished.slice(0, PREVIEW).map((s) =>
                lowStock ? (
                  <ShortRow
                    key={s.sku}
                    to="/inventory"
                    name={s.productName}
                    sub={s.sku}
                    have={s.available}
                    need={lowStock.threshold}
                    unit="khay"
                  />
                ) : (
                  <li key={s.sku}>
                    <Link
                      to="/inventory"
                      className="-mx-1 flex items-center gap-2 rounded px-1 py-1.5 hover:bg-rowalt"
                    >
                      <span className="min-w-0 flex-1 truncate text-small font-medium text-ink">
                        {s.productName}
                      </span>
                      <Chip tone="red">Còn {num(s.available)}</Chip>
                    </Link>
                  </li>
                ),
              )}
            </ul>
            <More count={finished.length - PREVIEW} what="quy cách" to="/inventory" />
          </Section>
        </>
      )}
    </Card>
  );
}
