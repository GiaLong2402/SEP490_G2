import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { Eye, Pencil, Plus, Save, Trash2 } from 'lucide-react';
import { useAuth } from '@/features/auth';
import { costingApi } from '@/features/costing/api';
import { useAction } from '@/shared/api/useAction';
import { formatThousands, money, parseThousands } from '@/shared/lib/format';
import {
  Alert,
  Button,
  Card,
  Chip,
  ConfirmDialog,
  DataTable,
  Drawer,
  Field,
  Input,
  PageHeader,
  PageLoading,
  Select,
  Textarea,
  type Column,
} from '@/shared/ui';
import { productionOverheadApi } from '../api';
import {
  OVERHEAD_CATEGORIES,
  OVERHEAD_CATEGORY_LABEL,
  billingCycleLabel,
  type ProductionOverheadCategory,
  type ProductionOverheadMonth,
} from '../types';

const NOTE_MAX = 500;
const DESC_MAX = 255;
/** Trần số tiền một dòng — tránh nhập nhầm thêm số 0. */
const AMOUNT_MAX = 10_000_000_000;
const YM_RE = /^\d{4}-(0[1-9]|1[0-2])$/;

function currentYearMonth() {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

/** Tháng mới nhất được chọn = tháng hiện tại (không cho tương lai). */
function maxSelectableYearMonth() {
  return currentYearMonth();
}

type DraftLine = {
  key: string;
  category: ProductionOverheadCategory;
  /** Chỉ chữ số — hiển thị qua formatThousands. */
  amountText: string;
  description: string;
};

type LineErrors = { amount?: string; description?: string };

let draftKey = 0;
function newLine(partial?: Partial<DraftLine>): DraftLine {
  return {
    key: `d-${++draftKey}`,
    category: partial?.category ?? 'ELECTRICITY',
    amountText: partial?.amountText ?? '',
    description: partial?.description ?? '',
  };
}

function fingerprint(note: string, lines: DraftLine[]) {
  return JSON.stringify({
    note: note.trim(),
    lines: lines.map((l) => ({
      category: l.category,
      amountText: l.amountText,
      description: l.description.trim(),
    })),
  });
}

function parseAmount(amountText: string): number | null {
  const raw = parseThousands(amountText);
  if (!raw) return null;
  const n = Number(raw);
  return Number.isFinite(n) ? n : null;
}

function validateYearMonth(ym: string): string | undefined {
  if (!YM_RE.test(ym)) return 'Chọn tháng hợp lệ (yyyy-MM)';
  if (ym > maxSelectableYearMonth()) return 'Không chọn tháng trong tương lai';
  return undefined;
}

export default function ProductionOverheadPage() {
  const { can } = useAuth();
  const canEdit = can('admin') || can('approve');
  const maxYm = maxSelectableYearMonth();
  const [searchParams] = useSearchParams();

  const listQ = useQuery({ queryKey: ['production-overheads'], queryFn: productionOverheadApi.list });
  const periodsQ = useQuery({ queryKey: ['cost-periods'], queryFn: costingApi.list });
  const [yearMonth, setYearMonth] = useState(() => {
    const ym = searchParams.get('ym');
    if (ym && /^\d{4}-(0[1-9]|1[0-2])$/.test(ym) && ym <= maxYm) return ym;
    return currentYearMonth();
  });
  const [note, setNote] = useState('');
  const [lines, setLines] = useState<DraftLine[]>([newLine()]);
  const [touched, setTouched] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);
  const [dupWarn, setDupWarn] = useState<string | null>(null);

  const [deleting, setDeleting] = useState<ProductionOverheadMonth | null>(null);
  const [pendingYm, setPendingYm] = useState<string | null>(null);
  const [overwriteOpen, setOverwriteOpen] = useState(false);
  const [viewYm, setViewYm] = useState<string | null>(null);

  const baselineRef = useRef(fingerprint('', [newLine({ amountText: '' })]));
  const skipLoadRef = useRef(false);

  const detailQ = useQuery({
    queryKey: ['production-overhead', yearMonth],
    queryFn: () => productionOverheadApi.get(yearMonth),
    retry: false,
  });

  const viewQ = useQuery({
    queryKey: ['production-overhead-view', viewYm],
    queryFn: () => productionOverheadApi.get(viewYm!),
    enabled: viewYm != null,
    retry: false,
  });

  const applyLoaded = (nextNote: string, nextLines: DraftLine[]) => {
    setNote(nextNote);
    setLines(nextLines);
    setTouched(false);
    setFormError(null);
    setDupWarn(null);
    baselineRef.current = fingerprint(nextNote, nextLines);
  };

  useEffect(() => {
    if (skipLoadRef.current) {
      skipLoadRef.current = false;
      return;
    }
    if (detailQ.isFetching) return;
    if (detailQ.isSuccess && detailQ.data) {
      const nextLines = detailQ.data.lines.length
        ? detailQ.data.lines.map((l) =>
            newLine({
              category: l.category,
              amountText: l.amount > 0 ? String(Math.round(l.amount)) : '',
              description: l.description ?? '',
            }),
          )
        : [newLine()];
      applyLoaded(detailQ.data.note ?? '', nextLines);
      return;
    }
    if (detailQ.isError) {
      applyLoaded('', [newLine()]);
    }
  }, [yearMonth, detailQ.isFetching, detailQ.isSuccess, detailQ.isError, detailQ.data]);

  const dirty = fingerprint(note, lines) !== baselineRef.current;
  const monthExists = (listQ.data ?? []).some((m) => m.yearMonth === yearMonth);
  const ymError = validateYearMonth(yearMonth);
  const yearMonthLocked =
    detailQ.data?.costPeriodClosed === true ||
    (listQ.data ?? []).some((m) => m.yearMonth === yearMonth && m.costPeriodClosed) ||
    (periodsQ.data ?? []).some((p) => p.yearMonth === yearMonth && p.status === 'CLOSED');
  const formEditable = canEdit && !yearMonthLocked;

  const total = useMemo(
    () =>
      lines.reduce((s, l) => {
        const n = parseAmount(l.amountText);
        return s + (n != null && n > 0 ? n : 0);
      }, 0),
    [lines],
  );

  const duplicateCategories = useMemo(() => {
    const counts = new Map<ProductionOverheadCategory, number>();
    for (const l of lines) {
      if (!parseAmount(l.amountText) && !l.description.trim()) continue;
      counts.set(l.category, (counts.get(l.category) ?? 0) + 1);
    }
    return [...counts.entries()]
      .filter(([, n]) => n > 1)
      .map(([c]) => OVERHEAD_CATEGORY_LABEL[c]);
  }, [lines]);

  const lineErrors = useMemo(() => {
    const map = new Map<string, LineErrors>();
    if (!touched) return map;
    for (const l of lines) {
      const err: LineErrors = {};
      const empty = !l.amountText && !l.description.trim();
      if (empty) {
        map.set(l.key, err);
        continue;
      }
      const amount = parseAmount(l.amountText);
      if (amount == null || amount <= 0) err.amount = 'Nhập số tiền > 0';
      else if (amount > AMOUNT_MAX) err.amount = 'Số tiền quá lớn (tối đa 10 tỷ)';
      if (l.description.length > DESC_MAX) err.description = `Tối đa ${DESC_MAX} ký tự`;
      map.set(l.key, err);
    }
    return map;
  }, [lines, touched]);

  const noteError =
    touched && note.length > NOTE_MAX ? `Tối đa ${NOTE_MAX} ký tự` : undefined;

  const hasBlockingLineError = [...lineErrors.values()].some((e) => e.amount || e.description);
  const validLineCount = lines.filter((l) => {
    const n = parseAmount(l.amountText);
    return n != null && n > 0 && n <= AMOUNT_MAX && l.description.length <= DESC_MAX;
  }).length;

  const save = useAction(
    () => {
      const payloadLines = lines
        .map((l) => {
          const amount = parseAmount(l.amountText);
          if (amount == null || amount <= 0) return null;
          return {
            category: l.category,
            amount,
            description: l.description.trim() || null,
          };
        })
        .filter((l): l is NonNullable<typeof l> => l != null);
      return productionOverheadApi.upsert(yearMonth, {
        note: note.trim() || null,
        lines: payloadLines,
      });
    },
    {
      success: (m) => `Đã lưu chi phí tháng ${m.yearMonth}`,
      onDone: (m) => {
        setOverwriteOpen(false);
        setTouched(false);
        setFormError(null);
        const nextLines = m.lines.length
          ? m.lines.map((l) =>
              newLine({
                category: l.category,
                amountText: l.amount > 0 ? String(Math.round(l.amount)) : '',
                description: l.description ?? '',
              }),
            )
          : [newLine()];
        applyLoaded(m.note ?? '', nextLines);
        skipLoadRef.current = true;
        void listQ.refetch();
        void detailQ.refetch();
      },
    },
  );

  const remove = useAction((ym: string) => productionOverheadApi.remove(ym), {
    success: () => 'Đã xóa chi phí tháng',
    onDone: () => {
      setDeleting(null);
      if (deleting?.yearMonth === yearMonth) {
        applyLoaded('', [newLine()]);
        skipLoadRef.current = true;
      }
      void listQ.refetch();
      void detailQ.refetch();
    },
  });

  const requestYearMonthChange = (next: string) => {
    if (next === yearMonth) return;
    if (!YM_RE.test(next)) return;
    if (next > maxSelectableYearMonth()) {
      setFormError('Không chọn tháng trong tương lai');
      return;
    }
    if (dirty) {
      setPendingYm(next);
      return;
    }
    setYearMonth(next);
  };

  const trySave = () => {
    setTouched(true);
    setFormError(null);
    setDupWarn(null);

    if (yearMonthLocked) {
      setFormError(
        `Kỳ giá vốn ${yearMonth} đã khóa sổ — mở lại kỳ trên Giá vốn theo kỳ trước khi sửa chi phí SX`,
      );
      return;
    }

    const ymErr = validateYearMonth(yearMonth);
    if (ymErr) {
      setFormError(ymErr);
      return;
    }
    if (note.length > NOTE_MAX) {
      setFormError(`Ghi chú tháng tối đa ${NOTE_MAX} ký tự`);
      return;
    }

    let blocking = false;
    let valid = 0;
    let skippedEmpty = 0;
    for (const l of lines) {
      const empty = !l.amountText && !l.description.trim();
      if (empty) {
        skippedEmpty += 1;
        continue;
      }
      const amount = parseAmount(l.amountText);
      if (amount == null || amount <= 0 || amount > AMOUNT_MAX || l.description.length > DESC_MAX) {
        blocking = true;
        continue;
      }
      valid += 1;
    }
    if (blocking) {
      setFormError('Sửa các dòng lỗi trước khi lưu');
      return;
    }
    if (valid === 0) {
      setFormError('Cần ít nhất một dòng chi phí với số tiền > 0');
      return;
    }
    if (duplicateCategories.length) {
      setDupWarn(
        `Có nhiều dòng cùng loại: ${duplicateCategories.join(', ')}. Có thể gộp hoặc giữ nếu là hóa đơn khác nhau.`,
      );
    }
    if (skippedEmpty > 0 && valid > 0) {
      // Dòng trống bỏ qua im lặng — đã đủ dòng hợp lệ.
    }
    if (monthExists) {
      setOverwriteOpen(true);
      return;
    }
    save.mutate();
  };

  const monthColumns: Column<ProductionOverheadMonth>[] = [
    {
      key: 'ym',
      header: 'Tháng',
      cell: (r) => (
        <span className="inline-flex flex-col gap-0.5">
          <span className="inline-flex flex-wrap items-center gap-2">
            <span className="font-medium tabular-nums">{r.yearMonth}</span>
            {r.costPeriodClosed && <Chip tone="green">Đã khóa sổ</Chip>}
          </span>
          <span className="text-small text-ink-muted">
            {billingCycleLabel(r.yearMonth, r.cycleStart, r.cycleEnd)}
          </span>
        </span>
      ),
    },
    {
      key: 'total',
      header: 'Tổng',
      align: 'right',
      cell: (r) => money(r.totalAmount),
    },
    {
      key: 'note',
      header: 'Ghi chú',
      cell: (r) => r.note || '—',
    },
    {
      key: 'actions',
      header: '',
      align: 'right',
      cell: (r) => (
        <div className="flex justify-end gap-1">
          <Button
            variant="ghost"
            className="!h-8 !px-2"
            onClick={() => setViewYm(r.yearMonth)}
            icon={<Eye size={14} />}
          >
            Chi tiết
          </Button>
          {canEdit && !r.costPeriodClosed && r.yearMonth <= maxSelectableYearMonth() && (
            <Button
              variant="ghost"
              className="!h-8 !px-2"
              onClick={() => requestYearMonthChange(r.yearMonth)}
              aria-label="Sửa"
              icon={<Pencil size={14} />}
            />
          )}
          {canEdit && !r.costPeriodClosed && (
            <Button
              variant="ghost"
              className="!h-8 !px-2"
              onClick={() => setDeleting(r)}
              aria-label="Xóa"
              icon={<Trash2 size={14} />}
            />
          )}
        </div>
      ),
    },
  ];

  const emptyList = !listQ.data?.length;

  return (
    <>
      <PageHeader
        title="Chi phí sản xuất"
        subtitle="Điện/nước/gas… theo chu kỳ 25 tháng trước → hết 24 tháng sau"
        actions={
          canEdit ? (
            <Button
              variant="primary"
              icon={<Save size={16} />}
              loading={save.isPending}
              disabled={!formEditable || save.isPending || !dirty}
              title={
                yearMonthLocked
                  ? `Kỳ ${yearMonth} đã khóa sổ — mở lại kỳ trước khi sửa`
                  : !dirty
                    ? 'Chưa có thay đổi'
                    : ymError ||
                      noteError ||
                      (hasBlockingLineError ? 'Có dòng chưa hợp lệ' : undefined) ||
                      (validLineCount === 0 ? 'Cần ít nhất một dòng có số tiền' : undefined)
              }
              onClick={trySave}
            >
              Lưu tháng {yearMonth}
            </Button>
          ) : undefined
        }
      />

      {yearMonthLocked && (
        <div className="mb-3">
          <Alert tone="warning">
            Kỳ giá vốn {yearMonth} đã khóa sổ — chỉ xem. Muốn sửa/xóa chi phí SX: mở lại kỳ trên Giá vốn theo kỳ,
            chỉnh xong rồi khóa lại.
          </Alert>
        </div>
      )}
      {formError && (
        <div className="mb-3">
          <Alert tone="danger">{formError}</Alert>
        </div>
      )}
      {dupWarn && !formError && (
        <div className="mb-3">
          <Alert tone="warning">{dupWarn}</Alert>
        </div>
      )}

      <div className="mb-4 grid gap-4 lg:grid-cols-[300px_1fr]">
        <Card title="Tháng" flush>
          <div className="space-y-3 p-4">
            <Field
              label="Tháng"
              required
              error={touched ? ymError : undefined}
              tip="Nhãn tháng = hóa đơn từ ngày 25 tháng trước đến hết ngày 24 tháng này (vd. 2026-11 = 25/10→24/11). Không chọn tháng tương lai."
            >
              <Input
                type="month"
                max={maxYm}
                value={yearMonth}
                onChange={(e) => requestYearMonthChange(e.target.value)}
              />
            </Field>
            <p className="text-small text-ink-muted">
              Áp dụng:{' '}
              <span className="tabular-nums text-ink">
                {billingCycleLabel(yearMonth, detailQ.data?.cycleStart, detailQ.data?.cycleEnd)}
              </span>
            </p>
            <Field
              label="Ghi chú tháng"
              error={noteError}
              hint={`${note.length}/${NOTE_MAX}`}
            >
              <Textarea
                rows={3}
                value={note}
                disabled={!formEditable}
                maxLength={NOTE_MAX + 50}
                onChange={(e) => setNote(e.target.value)}
                placeholder="Vd. Hóa đơn điện nước tháng 11"
              />
            </Field>
          </div>
        </Card>

        <Card
          title="Dòng chi phí"
          flush
          actions={
            formEditable ? (
              <Button
                variant="ghost"
                icon={<Plus size={14} />}
                onClick={() => setLines((prev) => [...prev, newLine()])}
              >
                Thêm dòng
              </Button>
            ) : undefined
          }
        >
          <div className="space-y-3 p-4">
            {lines.map((line, idx) => {
              const err = lineErrors.get(line.key);
              return (
                <div key={line.key} className="grid gap-2 sm:grid-cols-[150px_1fr_1.2fr_auto]">
                  <Field label={idx === 0 ? 'Loại' : '\u00a0'} required={idx === 0}>
                    <Select
                      value={line.category}
                      disabled={!formEditable}
                      onChange={(e) => {
                        const category = e.target.value as ProductionOverheadCategory;
                        setLines((prev) =>
                          prev.map((l) => (l.key === line.key ? { ...l, category } : l)),
                        );
                      }}
                    >
                      {OVERHEAD_CATEGORIES.map((c) => (
                        <option key={c} value={c}>
                          {OVERHEAD_CATEGORY_LABEL[c]}
                        </option>
                      ))}
                    </Select>
                  </Field>
                  <Field
                    label={idx === 0 ? 'Số tiền' : '\u00a0'}
                    required={idx === 0}
                    error={err?.amount}
                  >
                    <div
                      className={`flex h-[34px] w-full overflow-hidden rounded-sm border bg-card focus-within:border-primary focus-within:ring-2 focus-within:ring-primary/20 ${
                        err?.amount ? 'border-red-fg' : 'border-field'
                      } ${!formEditable ? 'bg-rowalt' : ''}`}
                    >
                      <input
                        inputMode="numeric"
                        disabled={!formEditable}
                        className="h-full min-w-0 flex-1 border-0 bg-transparent px-2.5 text-right text-body tabular-nums text-ink outline-none placeholder:text-ink-faint disabled:text-ink-faint"
                        placeholder="0"
                        value={formatThousands(line.amountText)}
                        onChange={(e) => {
                          const amountText = parseThousands(e.target.value);
                          setLines((prev) =>
                            prev.map((l) => (l.key === line.key ? { ...l, amountText } : l)),
                          );
                        }}
                      />
                      <span
                        aria-hidden
                        className="flex shrink-0 items-center border-l border-line bg-rowalt/70 px-2.5 text-small text-ink-muted"
                      >
                        ₫
                      </span>
                    </div>
                  </Field>
                  <Field
                    label={idx === 0 ? 'Mô tả' : '\u00a0'}
                    error={err?.description}
                    hint={
                      line.description.length > DESC_MAX - 20
                        ? `${line.description.length}/${DESC_MAX}`
                        : undefined
                    }
                  >
                    <Input
                      disabled={!formEditable}
                      value={line.description}
                      maxLength={DESC_MAX + 20}
                      onChange={(e) => {
                        const description = e.target.value;
                        setLines((prev) =>
                          prev.map((l) => (l.key === line.key ? { ...l, description } : l)),
                        );
                      }}
                    />
                  </Field>
                  {formEditable && (
                    <div className="flex items-end pb-0.5">
                      <Button
                        variant="ghost"
                        className="!h-8 !px-2"
                        disabled={lines.length <= 1}
                        onClick={() => setLines((prev) => prev.filter((l) => l.key !== line.key))}
                        aria-label="Xóa dòng"
                        icon={<Trash2 size={14} />}
                      />
                    </div>
                  )}
                </div>
              );
            })}
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line pt-3">
              <p className="text-small text-ink-muted">
                Lãi ròng = lợi nhuận gộp − chi phí chu kỳ 25→24 (chia đều theo ngày trên báo cáo).
              </p>
              <p className="text-body font-semibold tabular-nums text-ink">
                Tổng tháng: {money(total)}
              </p>
            </div>
          </div>
        </Card>
      </div>

      <Card title="Các tháng đã nhập" flush>
        <DataTable
          columns={monthColumns}
          rows={listQ.data ?? []}
          rowKey={(r) => r.id}
          loading={listQ.isLoading}
          emptyText="Chưa nhập chi phí tháng nào"
          emptyAction={
            emptyList && canEdit ? (
              <Button
                variant="primary"
                onClick={() => {
                  requestYearMonthChange(currentYearMonth());
                  applyLoaded('', [newLine()]);
                }}
              >
                Thêm chi phí tháng này
              </Button>
            ) : undefined
          }
        />
      </Card>

      <Drawer
        open={viewYm != null}
        title={
          viewYm
            ? `Chi tiết ${viewYm} (${billingCycleLabel(viewYm, viewQ.data?.cycleStart, viewQ.data?.cycleEnd)})`
            : 'Chi tiết'
        }
        onClose={() => setViewYm(null)}
        width={520}
      >
        {viewQ.isLoading && <PageLoading />}
        {viewQ.isError && (
          <Alert tone="danger">Không tải được chi tiết tháng {viewYm}.</Alert>
        )}
        {viewQ.data && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-baseline justify-between gap-2">
              <p className="text-small text-ink-muted">
                {viewQ.data.note?.trim() ? viewQ.data.note : 'Không có ghi chú tháng'}
              </p>
              <p className="text-body font-semibold tabular-nums">{money(viewQ.data.totalAmount)}</p>
            </div>
            {viewQ.data.lines.length === 0 ? (
              <p className="text-small text-ink-muted">Tháng này chưa có dòng chi phí.</p>
            ) : (
              <div className="overflow-x-auto rounded-md border border-line">
                <table className="w-full text-left text-body">
                  <thead className="bg-rowalt text-micro font-semibold uppercase tracking-wide text-ink-muted">
                    <tr>
                      <th className="px-3 py-2">Loại</th>
                      <th className="px-3 py-2 text-right">Số tiền</th>
                      <th className="px-3 py-2">Mô tả</th>
                    </tr>
                  </thead>
                  <tbody>
                    {viewQ.data.lines.map((line) => (
                      <tr key={line.id ?? `${line.category}-${line.amount}`} className="border-t border-line">
                        <td className="px-3 py-2">{OVERHEAD_CATEGORY_LABEL[line.category]}</td>
                        <td className="px-3 py-2 text-right tabular-nums">{money(line.amount)}</td>
                        <td className="px-3 py-2 text-ink-muted">{line.description?.trim() || '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            {canEdit &&
              viewYm &&
              viewYm <= maxSelectableYearMonth() &&
              !viewQ.data?.costPeriodClosed &&
              !(listQ.data ?? []).some((m) => m.yearMonth === viewYm && m.costPeriodClosed) && (
              <Button
                variant="secondary"
                icon={<Pencil size={14} />}
                onClick={() => {
                  const ym = viewYm;
                  setViewYm(null);
                  requestYearMonthChange(ym);
                }}
              >
                Sửa tháng này
              </Button>
            )}
          </div>
        )}
      </Drawer>

      <ConfirmDialog
        open={!!deleting}
        title="Xóa chi phí tháng?"
        message={deleting ? `Xóa toàn bộ dòng chi phí tháng ${deleting.yearMonth}. Không thể hoàn tác.` : ''}
        confirmLabel="Xóa"
        danger
        loading={remove.isPending}
        onConfirm={() => deleting && remove.mutate(deleting.yearMonth)}
        onClose={() => setDeleting(null)}
      />

      <ConfirmDialog
        open={pendingYm != null}
        title="Chưa lưu thay đổi"
        message="Form đang có chỉnh sửa chưa lưu. Đổi tháng sẽ mất các thay đổi này."
        confirmLabel="Đổi tháng"
        danger
        onConfirm={() => {
          if (pendingYm) setYearMonth(pendingYm);
          setPendingYm(null);
        }}
        onClose={() => setPendingYm(null)}
      />

      <ConfirmDialog
        open={overwriteOpen}
        title="Ghi đè tháng đã có?"
        message={`Tháng ${yearMonth} đã có chi phí. Lưu sẽ thay toàn bộ dòng bằng nội dung hiện tại.`}
        confirmLabel="Ghi đè và lưu"
        loading={save.isPending}
        onConfirm={() => save.mutate()}
        onClose={() => setOverwriteOpen(false)}
      />
    </>
  );
}
