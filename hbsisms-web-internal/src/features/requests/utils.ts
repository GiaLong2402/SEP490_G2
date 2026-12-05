import type { CustomerAddress } from '@/shared/domain/entities';
import type { RequestListItem } from './types';

function normAddr(s: string) {
  return s.toLowerCase().replace(/\s+/g, ' ').trim();
}

export function formatCustomerAddress(a: CustomerAddress) {
  return [a.line1, a.ward, a.province || a.district].filter(Boolean).join(', ');
}

/** Khớp địa chỉ chữ trên yêu cầu với sổ địa chỉ khách để lấy khoảng cách tới shop. */
export function matchAddress(addresses: CustomerAddress[], contactAddress: string | null | undefined) {
  if (!addresses.length) return null;
  if (contactAddress?.trim()) {
    const target = normAddr(contactAddress);
    const hit = addresses.find((a) => {
      const full = normAddr(formatCustomerAddress(a));
      return full === target || full.includes(target) || target.includes(full) || target.includes(normAddr(a.line1));
    });
    if (hit) return hit;
  }
  return addresses.find((a) => a.isDefault) ?? (addresses.length === 1 ? addresses[0] : null);
}

export function matchDistanceKm(addresses: CustomerAddress[], contactAddress: string | null | undefined) {
  return matchAddress(addresses, contactAddress)?.distanceKm ?? null;
}

/** Tách summary thành các đoạn theo xuống dòng hoặc " — " trước các nhãn metadata. */
function splitSummarySegments(summary: string | null | undefined): string[] {
  const raw = summary?.trim();
  if (!raw) return [];
  return raw
    .split(/\n+/)
    .flatMap((line) => line.split(/\s*[—–]\s*(?=SĐT liên hệ:|Địa chỉ nhận:|Ghi chú:)/i))
    .map((s) => s.trim())
    .filter(Boolean);
}

/** Tách phần sản phẩm khỏi summary dạng portal: "SP - quy cách × N khay ..." */
export function summaryProductPart(summary: string | null | undefined) {
  const segments = splitSummarySegments(summary);
  if (!segments.length) return null;
  const first = segments.find((s) => !/^(?:SĐT liên hệ|Địa chỉ nhận|Ghi chú):/i.test(s)) ?? segments[0];
  const cleaned = first
    .replace(/\s*SĐT liên hệ:.*$/i, '')
    .replace(/\s*[×x]\s*\d+\s*khay.*$/i, '')
    .replace(/\s+-\s+(?=Khay\b|Túi\b|Hộp\b|Gói\b|Thùng\b|Kg\b)/i, ' · ')
    .trim();
  return cleaned || first;
}

export function summaryContactPhone(summary: string | null | undefined) {
  if (!summary?.trim()) return null;
  const m = summary.match(/SĐT liên hệ:\s*([^\n—–]+?)(?=\s*(?:Địa chỉ nhận:|Ghi chú:|$))/i);
  return m?.[1]?.trim() || null;
}

export function summaryAddressPart(summary: string | null | undefined) {
  if (!summary?.trim()) return null;
  const m = summary.match(/Địa chỉ nhận:\s*([^\n]+?)(?=\s*(?:[—–]\s*Ghi chú:|$))/i);
  return m?.[1]?.trim() || null;
}

export function summaryNotePart(summary: string | null | undefined) {
  if (!summary?.trim()) return null;
  const m = summary.match(/Ghi chú:\s*([^\n]+)/i);
  return m?.[1]?.trim() || null;
}

/**
 * Phần chi tiết còn lại của summary sau khi bỏ dòng "SP · quy cách × N khay"
 * và bỏ "Ghi chú:" (đã tách riêng), giữ lại SĐT liên hệ & Địa chỉ nhận.
 */
export function summaryDetailBody(summary: string | null | undefined, hasStructuredHeader: boolean) {
  const segments = splitSummarySegments(summary);
  if (!segments.length) return null;
  const hasMetadata = segments.some((s) => /^(?:SĐT liên hệ|Địa chỉ nhận|Ghi chú):/i.test(s));
  if (!hasStructuredHeader && !hasMetadata) {
    return summary?.trim() || null;
  }
  const kept = segments.filter((s, idx) => {
    if (/^Ghi chú:/i.test(s)) return false;
    if (idx === 0 && !/^(?:SĐT liên hệ|Địa chỉ nhận):/i.test(s) && (hasStructuredHeader || /[×x]\s*\d+\s*khay/i.test(s))) {
      return false;
    }
    return true;
  });
  return kept.length ? kept.join('\n') : null;
}

export function requestShipAddress(r: RequestListItem, addresses: CustomerAddress[]) {
  if (r.contactAddress?.trim()) return r.contactAddress.trim();
  const fromSummary = summaryAddressPart(r.summary);
  if (fromSummary) return fromSummary;
  const matched = matchAddress(addresses, r.contactAddress);
  return matched ? formatCustomerAddress(matched) : null;
}

export function summaryTrayQty(summary: string | null | undefined) {
  if (!summary) return null;
  const m = summary.match(/[×x]\s*(\d+)\s*khay/i) ?? summary.match(/(\d+)\s*khay/i);
  return m ? Number(m[1]) : null;
}

export function requestTrayQty(r: RequestListItem) {
  if (r.requestedQty != null && r.requestedQty > 0) return r.requestedQty;
  const lines = r.lines ?? [];
  if (lines.length) return lines.reduce((s, l) => s + (l.qtyKhay || l.qty || 0), 0);
  return summaryTrayQty(r.summary);
}

export function requestProductLabel(r: RequestListItem) {
  const lines = r.lines ?? [];
  if (lines.length) {
    const first = lines[0];
    const pack = first.packLabel ? ` · ${first.packLabel}` : '';
    const more = lines.length > 1 ? ` (+${lines.length - 1} dòng)` : '';
    return `${first.productName ?? first.sku}${pack}${more}`;
  }
  return summaryProductPart(r.summary);
}

export function quoteNewPath(r: Pick<RequestListItem, 'id' | 'customerId'>) {
  return r.customerId ? `/quotes/new?requestId=${r.id}&customerId=${r.customerId}` : `/quotes/new?requestId=${r.id}`;
}
