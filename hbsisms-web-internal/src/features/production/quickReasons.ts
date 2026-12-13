/** Lý do lưu dạng "Lý do chọn nhanh: ghi chú". Chọn "Khác" thì chỉ có lời tự ghi. */
export const isReason = (text: string | null | undefined, quick: string) =>
  text === quick || !!text?.startsWith(`${quick}:`);

/** Tách lý do và ghi chú để hiện riêng. */
export function reasonParts(text: string, quicks: readonly string[]): { reason: string; note: string | null } {
  const quick = quicks.find((q) => isReason(text, q));
  return quick ? { reason: quick, note: text.slice(quick.length + 1).trim() || null } : { reason: text, note: null };
}
