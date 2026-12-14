/** Phân số nhỏ hơn 1 như "1/3" (hai số từ 1 đến 99); giống kiểm tra ở API. */
export function isFractionBelowOne(value: string) {
  const match = /^([1-9]\d?)\/([1-9]\d?)$/.exec(value.replace(/ /g, ''));
  return match !== null && Number(match[1]) < Number(match[2]);
}
