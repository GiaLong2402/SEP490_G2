/**
 * Luật tên đăng nhập / mật khẩu tài khoản nội bộ (Long chốt 30/11/2026).
 * Dùng chung cho màn Đăng nhập và form Người dùng (tạo / đặt lại mật khẩu).
 *
 * Tên đăng nhập: 3–20 ký tự, chỉ chữ không dấu, số, . _ - ; có ít nhất 1 số và 1 dấu . _ -
 * Mật khẩu:      8–20 ký tự, chỉ chữ không dấu, số, . _ - ; có ít nhất 1 số và 1 dấu . _ -
 * (Mức tối thiểu 3 / 8 khớp với API khi tạo tài khoản.)
 */
const ALLOWED_CHARS = /^[A-Za-z0-9._-]+$/;
const HAS_DIGIT = /\d/;
const HAS_SPECIAL = /[._-]/;
const USERNAME_LENGTH = /^.{3,20}$/;
const PASSWORD_LENGTH = /^.{8,20}$/;

export interface CredentialRule {
  label: string;
  test: (value: string) => boolean;
}

/** Danh sách yêu cầu hiện ra khi đang gõ (đạt → tick xanh). */
// Luật "chỉ gồm chữ không dấu, số, . _ -" không nằm trong danh sách; gõ sai thì báo lỗi khi rời ô.
export const USERNAME_RULES: CredentialRule[] = [
  { label: 'Từ 3 đến 20 ký tự', test: (v) => USERNAME_LENGTH.test(v.trim()) },
  { label: 'Có ít nhất 1 chữ số', test: (v) => HAS_DIGIT.test(v) },
  { label: 'Có ít nhất 1 ký tự đặc biệt', test: (v) => HAS_SPECIAL.test(v) },
];

export const PASSWORD_RULES: CredentialRule[] = [
  { label: 'Từ 8 đến 20 ký tự', test: (v) => PASSWORD_LENGTH.test(v) },
  { label: 'Có ít nhất 1 chữ số', test: (v) => HAS_DIGIT.test(v) },
  { label: 'Có ít nhất 1 ký tự đặc biệt', test: (v) => HAS_SPECIAL.test(v) },
];

/** Lỗi đầu tiên của tên đăng nhập (đã bỏ khoảng trắng đầu/cuối), hoặc undefined nếu hợp lệ. */
export function usernameError(raw: string): string | undefined {
  const value = raw.trim();
  if (!value) return 'Vui lòng nhập tên đăng nhập';
  if (!ALLOWED_CHARS.test(value)) return 'Chỉ dùng chữ không dấu, số và các dấu . _ -';
  if (!USERNAME_LENGTH.test(value)) return 'Tên đăng nhập từ 3 đến 20 ký tự';
  if (!HAS_DIGIT.test(value)) return 'Tên đăng nhập phải có ít nhất 1 chữ số';
  if (!HAS_SPECIAL.test(value)) return 'Tên đăng nhập phải có ít nhất 1 ký tự đặc biệt';
  return undefined;
}

/** Lỗi đầu tiên của mật khẩu (giữ nguyên như người dùng gõ), hoặc undefined nếu hợp lệ. */
export function passwordError(value: string): string | undefined {
  if (!value) return 'Vui lòng nhập mật khẩu';
  if (!ALLOWED_CHARS.test(value)) return 'Chỉ dùng chữ không dấu, số và các dấu . _ -';
  if (!PASSWORD_LENGTH.test(value)) return 'Mật khẩu từ 8 đến 20 ký tự';
  if (!HAS_DIGIT.test(value)) return 'Mật khẩu phải có ít nhất 1 chữ số';
  if (!HAS_SPECIAL.test(value)) return 'Mật khẩu phải có ít nhất 1 ký tự đặc biệt';
  return undefined;
}
