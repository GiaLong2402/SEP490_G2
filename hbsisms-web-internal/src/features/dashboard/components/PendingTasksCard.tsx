import type { ReactNode } from 'react';
import {
  ChevronRight,
  CircleCheck,
  ClipboardCheck,
  Factory,
  PackageOpen,
  PackagePlus,
  Tag,
  TriangleAlert,
  Warehouse,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { date, num } from '@/shared/lib/format';
import { Card, Chip } from '@/shared/ui';
import type { DashboardTasks, PendingTaskGroup } from '../types';

type GroupKey = PendingTaskGroup['key'];
type TaskItem = PendingTaskGroup['items'][number];

/** Tên ngắn trên ô + biểu tượng. Nhóm "Cần duyệt" trước, "Việc kho" sau. */
const groupMeta: Record<GroupKey, { short: string; icon: ReactNode; section: 'approve' | 'warehouse' }> = {
  damage_report: { short: 'Báo hỏng', icon: <TriangleAlert size={14} />, section: 'approve' },
  customer_price: { short: 'Giá B2B', icon: <Tag size={14} />, section: 'approve' },
  other_approval: { short: 'Duyệt khác', icon: <ClipboardCheck size={14} />, section: 'approve' },
  production_approval: { short: 'Lệnh SX', icon: <Factory size={14} />, section: 'approve' },
  raw_receipt: { short: 'Nhập NVL', icon: <PackagePlus size={14} />, section: 'warehouse' },
  material_issue: { short: 'Xuất NVL', icon: <PackageOpen size={14} />, section: 'warehouse' },
  finished_receipt: { short: 'Cất TP', icon: <Warehouse size={14} />, section: 'warehouse' },
};

const sections: { key: 'approve' | 'warehouse'; title: string }[] = [
  { key: 'approve', title: 'Cần duyệt' },
  { key: 'warehouse', title: 'Việc kho' },
];

const DAY = 86_400_000;

function daysSince(iso: string | null) {
  if (!iso) return 0;
  return Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / DAY));
}

function daysLate(isoDate: string | null) {
  if (!isoDate) return 0;
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  return Math.round((today.getTime() - new Date(`${isoDate}T00:00:00`).getTime()) / DAY);
}

function urgentReason(key: GroupKey, item: TaskItem) {
  if (key === 'raw_receipt' && item.dueDate) {
    const late = daysLate(item.dueDate);
    return `Trễ ${num(late)} ngày (${date(item.dueDate)})`;
  }
  if ((key === 'production_approval' || key === 'material_issue') && item.dueDate) {
    const late = daysLate(item.dueDate);
    return late <= 0 ? 'Hạn hôm nay' : `Quá hạn ${num(late)} ngày`;
  }
  const waited = daysSince(item.createdAt);
  return waited >= 1 ? `Chờ ${num(waited)} ngày` : 'Chờ >1 ngày';
}

function GroupTile({ group }: { group: PendingTaskGroup }) {
  const meta = groupMeta[group.key];
  const urgent = group.urgentCount > 0;
  return (
    <Link
      to={group.link}
      className={`flex min-w-0 items-center gap-2 rounded-md border px-2.5 py-2 transition-colors hover:bg-rowalt ${
        urgent ? 'border-red-fg/35 border-l-[3px] border-l-red-fg bg-red-bg/30' : 'border-line bg-card'
      }`}
    >
      <span
        className={`flex h-7 w-7 shrink-0 items-center justify-center rounded-full ${
          urgent ? 'bg-red-bg text-red-fg' : 'bg-amber-bg text-amber-fg'
        }`}
        aria-hidden
      >
        {meta.icon}
      </span>
      <span className="min-w-0 flex-1">
        <span className="block truncate text-small font-medium leading-snug text-ink">{meta.short}</span>
        <span className="block text-micro leading-4 text-ink-faint">
          {urgent ? <span className="text-red-fg">{num(group.urgentCount)} gấp</span> : 'Không gấp'}
        </span>
      </span>
      <span className="num shrink-0 text-[20px] font-bold leading-none tabular-nums text-ink">
        {num(group.count)}
      </span>
    </Link>
  );
}

/** Việc chờ: list gấp nổi trước, ô đếm gọn theo nhóm. */
export function PendingTasksCard({ pending }: { pending: NonNullable<DashboardTasks['pending']> }) {
  const urgentItems = pending.groups.flatMap((g) =>
    g.items.filter((i) => i.urgent).map((i) => ({ group: g, item: i })),
  );
  const hiddenUrgent = pending.urgent - urgentItems.length;

  return (
    <Card
      title="Việc chờ xử lý"
      actions={
        pending.total > 0 ? (
          <span className="flex items-center gap-1.5 text-small text-ink-muted">
            {num(pending.total)} việc
            {pending.urgent > 0 && <Chip tone="red">{num(pending.urgent)} gấp</Chip>}
          </span>
        ) : undefined
      }
    >
      {pending.groups.length === 0 ? (
        <div className="flex items-center justify-center gap-2 py-6 text-ink-muted">
          <CircleCheck size={18} className="text-green-fg" aria-hidden />
          Không còn việc nào đang chờ
        </div>
      ) : (
        <div className="space-y-4">
          {/* Việc gấp trước — dễ nhìn, hành động ngay */}
          <div>
            <div className="mb-2 flex items-center justify-between gap-2">
              <div className="text-micro font-semibold uppercase tracking-wide text-ink-faint">
                Cần làm ngay
              </div>
              {urgentItems.length > 0 && (
                <span className="text-micro text-red-fg">{num(urgentItems.length)} việc</span>
              )}
            </div>
            {urgentItems.length === 0 ? (
              <p className="rounded-md border border-line bg-canvas px-3 py-2.5 text-small text-ink-muted">
                Không có việc gấp. Chọn nhóm bên dưới để xem danh sách.
              </p>
            ) : (
              <ul className="overflow-hidden rounded-md border border-red-fg/25 bg-card">
                {urgentItems.map(({ group, item }, idx) => (
                  <li
                    key={`${group.key}-${item.code ?? item.title}-${idx}`}
                    className="border-t border-line first:border-t-0"
                  >
                    <Link
                      to={item.link}
                      className="flex items-center gap-3 px-3 py-2.5 hover:bg-rowalt"
                    >
                      <span className="h-2 w-2 shrink-0 rounded-full bg-red-fg" aria-hidden />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate font-medium">
                          {item.code && <span className="num mr-1.5 text-primary">{item.code}</span>}
                          {item.title}
                        </span>
                        <span className="block truncate text-small leading-5 text-ink-muted">
                          {groupMeta[group.key].short}
                          {' · '}
                          <span className="text-red-fg">{urgentReason(group.key, item)}</span>
                        </span>
                      </span>
                      <ChevronRight size={14} className="shrink-0 text-ink-faint" aria-hidden />
                    </Link>
                  </li>
                ))}
                {hiddenUrgent > 0 && (
                  <li className="border-t border-line px-3 py-2 text-small text-ink-muted">
                    Còn {num(hiddenUrgent)} việc gấp khác — mở nhóm viền đỏ để xem hết.
                  </li>
                )}
              </ul>
            )}
          </div>

          {sections.map((s) => {
            const groups = pending.groups.filter((g) => groupMeta[g.key].section === s.key);
            if (groups.length === 0) return null;
            return (
              <div key={s.key}>
                <div className="mb-1.5 text-micro font-semibold uppercase tracking-wide text-ink-faint">
                  {s.title}
                </div>
                <div className="grid grid-cols-1 gap-1.5 sm:grid-cols-2">
                  {groups.map((g) => (
                    <GroupTile key={g.key} group={g} />
                  ))}
                </div>
              </div>
            );
          })}
        </div>
      )}
    </Card>
  );
}
