import { cloneElement, useEffect, useId, useState, type ReactElement } from 'react';
import { Plus, Trash2 } from 'lucide-react';
import { useAction } from '@/shared/api/useAction';
import type { ID } from '@/shared/domain/entities';
import { isPieceUnit } from '@/shared/lib/units';
import { Button, IconButton, InfoTip, Input, Modal, Select } from '@/shared/ui';
import { productsApi } from '../api';
import { useBomRawMaterials, useUnits } from '../hooks';
import type { BomDetail, BomLineInput } from '../types';

interface Row {
  key: number;
  rawMaterialId: string;
  qty: string;
  unitId: string;
  wastePercent: string;
}

let rowSeq = 0;
const emptyRow = (): Row => ({ key: ++rowSeq, rawMaterialId: '', qty: '', unitId: '', wastePercent: '' });

/** Lọc ô số khi gõ: đơn vị đếm (cái, cuộn…) chỉ giữ chữ số; còn lại cho số thập phân. Không nhận chữ, dấu âm. */
const cleanNumber = (raw: string, piece: boolean) =>
  piece
    ? raw.replace(/[.,].*$/, '').replace(/\D/g, '')
    : raw.replace(/,/g, '.').replace(/[^\d.]/g, '').replace(/(\..*)\./g, '$1');

interface RowErrors {
  material?: string;
  qty?: string;
  unit?: string;
  waste?: string;
}

/** Máy tính: mỗi nguyên liệu một dòng thẳng cột với tiêu đề. Điện thoại: nguyên liệu một hàng, ba ô còn lại hàng dưới. */
const ROW_GRID = 'grid grid-cols-[minmax(0,1fr)_minmax(0,1.8fr)_minmax(0,1fr)_32px] gap-x-2 gap-y-2 sm:grid-cols-[minmax(0,1fr)_88px_128px_88px_32px]';

/** Ô nhập trong bảng: nhãn cho trình đọc màn hình (chữ nhãn chỉ hiện trên điện thoại), lỗi nằm ngay dưới ô. */
function Cell({ label, error, className = '', children }: { label: string; error?: string; className?: string; children: ReactElement }) {
  const id = useId();
  return (
    <div className={`min-w-0 ${className}`}>
      <label htmlFor={id} className="mb-1 block text-small text-ink-muted sm:sr-only">{label}</label>
      {cloneElement(children, { id, 'aria-invalid': !!error || undefined, 'aria-describedby': error ? `${id}-msg` : undefined })}
      {error && <p id={`${id}-msg`} className="mt-1 text-small text-red-fg">{error}</p>}
    </div>
  );
}

export function BomFormModal({
  open,
  productId,
  productCode,
  bom,
  onClose,
}: {
  open: boolean;
  productId: ID;
  productCode: string;
  bom?: BomDetail;
  onClose: () => void;
}) {
  const materials = useBomRawMaterials(open);
  const units = useUnits({ activeOnly: true });
  const [rows, setRows] = useState<Row[]>([emptyRow()]);
  const [touched, setTouched] = useState(false);
  /** Ô đã gõ / rời khỏi → báo lỗi ngay ô đó, không chờ bấm Lưu. */
  const [seen, setSeen] = useState<Set<string>>(() => new Set());
  const see = (id: string) => setSeen((prev) => (prev.has(id) ? prev : new Set(prev).add(id)));
  const showErr = (id: string) => touched || seen.has(id);

  useEffect(() => {
    if (!open) return;
    setTouched(false);
    setSeen(new Set());
    if (bom?.lines.length) {
      setRows(
        bom.lines.map((line) => ({
          key: ++rowSeq,
          rawMaterialId: line.rawMaterialId != null ? String(line.rawMaterialId) : '',
          qty: String(line.qty),
          unitId: String(line.unitId),
          wastePercent: line.wastePercent != null ? String(line.wastePercent) : '',
        })),
      );
    } else {
      setRows([emptyRow()]);
    }
  }, [open, bom]);

  const materialOptions = (materials.data ?? []).filter((m) => m.isActive && m.code.toLowerCase() !== productCode.toLowerCase());

  const parsed: BomLineInput[] = rows.map((row) => ({
    rawMaterialId: row.rawMaterialId ? Number(row.rawMaterialId) : null,
    componentProductId: null,
    qty: Number(row.qty),
    unitId: Number(row.unitId),
    wastePercent: row.wastePercent.trim() === '' ? null : Number(row.wastePercent),
  }));

  const unitOf = (row: Row) => (units.data ?? []).find((u) => String(u.id) === row.unitId);
  const rowErrors = rows.map((row, index): RowErrors => {
    const e: RowErrors = {};
    if (!row.rawMaterialId) e.material = 'Chọn nguyên liệu';
    else if (rows.findIndex((r) => r.rawMaterialId === row.rawMaterialId) !== index) e.material = 'Nguyên liệu này đã có ở dòng trên';
    const unit = unitOf(row);
    const qty = Number(row.qty);
    if (row.qty.trim() === '') e.qty = 'Nhập số lượng';
    else if (Number.isNaN(qty) || qty <= 0) e.qty = 'Số lượng phải lớn hơn 0';
    else if (unit && isPieceUnit(unit.code) && !Number.isInteger(qty)) e.qty = `Đơn vị ${unit.name.toLowerCase()} chỉ nhập số nguyên`;
    if (!row.unitId) e.unit = 'Chọn đơn vị';
    if (row.wastePercent.trim() !== '') {
      const w = Number(row.wastePercent);
      if (Number.isNaN(w) || w < 0 || w >= 100) e.waste = 'Nhập từ 0 đến dưới 100';
    }
    return e;
  });
  // Cho phép lưu danh sách rỗng (xóa hết định mức).
  const valid = rowErrors.every((e) => !e.material && !e.qty && !e.unit && !e.waste);

  const save = useAction(
    () => productsApi.replaceBom(productId, { lines: rows.length === 0 ? [] : parsed }),
    { success: 'Đã lưu định mức NVL', onDone: onClose },
  );

  const setRow = (index: number, patch: Partial<Row>) => {
    setRows((list) => list.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  };

  const onPickMaterial = (index: number, rawMaterialId: string) => {
    const material = materialOptions.find((m) => String(m.id) === rawMaterialId);
    setRow(index, {
      rawMaterialId,
      unitId: material?.unitId != null ? String(material.unitId) : rows[index]?.unitId ?? '',
    });
  };

  return (
    <Modal
      open={open}
      title="Định mức nguyên liệu"
      onClose={onClose}
      width="lg"
      onSubmit={() => {
        setTouched(true);
        if (valid) save.mutate();
      }}
      footer={
        <>
          <Button onClick={onClose}>Hủy bỏ</Button>
          <Button type="submit" variant="primary" loading={save.isPending}>
            Lưu
          </Button>
        </>
      }
    >
      <div className="mb-3 flex items-center gap-1.5 text-ink-muted">
        Tính cho 1 kg thành phẩm
        <InfoTip label="Cách tính định mức">
          <span className="block">Khay 0,5 kg tự dùng một nửa phần nguyên liệu tính theo kg.</span>
          <span className="block">Khay xốp, màng bọc (cái, cuộn) tính theo từng khay.</span>
        </InfoTip>
      </div>
      {rows.length > 0 ? (
        <>
          <div className={`${ROW_GRID} border-b border-line pb-2 text-small font-medium text-ink-muted max-sm:hidden`}>
            <span>Nguyên liệu</span>
            <span>Số lượng</span>
            <span>Đơn vị</span>
            <span className="flex items-center gap-1">
              Hao hụt %
              <InfoTip label="Hao hụt là gì">
                <span className="block">Phần mất đi khi làm. Hao hụt 50% thì cần gấp đôi nguyên liệu.</span>
                <span className="block">Để trống là không hao hụt.</span>
              </InfoTip>
            </span>
          </div>
          <div className="max-sm:divide-y max-sm:divide-line sm:pt-1">
            {rows.map((row, index) => {
              const err = rowErrors[index];
              const piece = isPieceUnit(unitOf(row)?.code);
              return (
                <div key={row.key} className={`${ROW_GRID} items-start py-3 first:pt-0 sm:py-1 sm:first:pt-1`}>
                  <Cell label={`Nguyên liệu ${index + 1}`} className="col-span-4 sm:col-span-1" error={showErr(`mat-${row.key}`) ? err.material : undefined}>
                    <Select
                      value={row.rawMaterialId}
                      onChange={(e) => {
                        onPickMaterial(index, e.target.value);
                        see(`mat-${row.key}`);
                      }}
                      onBlur={() => see(`mat-${row.key}`)}
                    >
                      <option value="">Chọn nguyên liệu</option>
                      {materialOptions.map((m) => (
                        <option key={m.id} value={m.id}>
                          {m.name} ({m.code})
                        </option>
                      ))}
                    </Select>
                  </Cell>
                  <Cell label="Số lượng" error={showErr(`qty-${row.key}`) ? err.qty : undefined}>
                    <Input
                      className="text-right tabular-nums"
                      inputMode={piece ? 'numeric' : 'decimal'}
                      value={row.qty}
                      onChange={(e) => {
                        setRow(index, { qty: cleanNumber(e.target.value, piece) });
                        see(`qty-${row.key}`);
                      }}
                      onBlur={() => see(`qty-${row.key}`)}
                    />
                  </Cell>
                  <Cell label="Đơn vị" error={showErr(`unit-${row.key}`) ? err.unit : undefined}>
                    <Select
                      value={row.unitId}
                      onChange={(e) => {
                        setRow(index, { unitId: e.target.value });
                        see(`unit-${row.key}`);
                      }}
                      onBlur={() => see(`unit-${row.key}`)}
                    >
                      <option value="">Chọn</option>
                      {(units.data ?? []).map((u) => (
                        <option key={u.id} value={u.id}>{u.name}</option>
                      ))}
                    </Select>
                  </Cell>
                  <Cell label="Hao hụt %" error={showErr(`waste-${row.key}`) ? err.waste : undefined}>
                    <Input
                      className="text-right tabular-nums"
                      inputMode="decimal"
                      value={row.wastePercent}
                      onChange={(e) => {
                        setRow(index, { wastePercent: cleanNumber(e.target.value, false) });
                        see(`waste-${row.key}`);
                      }}
                      onBlur={() => see(`waste-${row.key}`)}
                    />
                  </Cell>
                  <div className="flex h-[34px] items-center justify-center max-sm:mt-5">
                    <IconButton
                      label={`Xóa nguyên liệu ${index + 1}`}
                      onClick={() => setRows((list) => (list.length <= 1 ? [emptyRow()] : list.filter((_, i) => i !== index)))}
                    >
                      <Trash2 size={14} />
                    </IconButton>
                  </div>
                </div>
              );
            })}
          </div>
        </>
      ) : (
        <p className="border-y border-line py-6 text-center text-ink-muted">Chưa có nguyên liệu nào</p>
      )}
      <div className="mt-3 flex justify-between gap-2">
        <Button icon={<Plus size={14} />} onClick={() => setRows((list) => [...list, emptyRow()])}>Thêm nguyên liệu</Button>
        {rows.length > 0 && <Button variant="ghost" onClick={() => setRows([])}>Xóa hết</Button>}
      </div>
    </Modal>
  );
}
