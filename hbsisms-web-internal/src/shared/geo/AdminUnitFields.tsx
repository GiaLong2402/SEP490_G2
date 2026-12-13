import { useMemo } from 'react';
import { Field, SearchSelect } from '@/shared/ui';
import { listProvinces, listWardsByProvinceCode, provinceCodeOf } from './vnAdmin';

type Props = {
  province: string | null;
  ward: string | null;
  onChange: (next: { province: string | null; ward: string | null }) => void;
  className?: string;
};

/** Cascade địa giới hành chính 2025: Tỉnh/thành → Phường/xã (không còn cấp quận/huyện). */
export function AdminUnitFields({ province, ward, onChange, className = '' }: Props) {
  const provinces = useMemo(() => listProvinces(), []);
  const provinceCode = provinceCodeOf(province);
  const wardOptions = useMemo(() => listWardsByProvinceCode(provinceCode), [provinceCode]);

  return (
    <div className={`contents ${className}`}>
      <Field label="Tỉnh/thành" required>
        <SearchSelect
          value={provinceCode ?? ''}
          options={provinces}
          placeholder="Gõ hoặc chọn"
          onChange={(code) => {
            if (code === provinceCode) return;
            const p = provinces.find((x) => x.code === code);
            onChange({ province: p?.name ?? null, ward: null });
          }}
        />
      </Field>

      <Field label="Phường/xã">
        <SearchSelect
          value={wardOptions.find((w) => w.name === ward)?.code ?? ''}
          options={wardOptions}
          disabled={!provinceCode}
          placeholder={provinceCode ? 'Gõ hoặc chọn' : 'Chọn tỉnh/thành trước'}
          onChange={(code) => {
            const w = wardOptions.find((x) => x.code === code);
            onChange({ province, ward: w?.name ?? null });
          }}
        />
      </Field>
    </div>
  );
}
