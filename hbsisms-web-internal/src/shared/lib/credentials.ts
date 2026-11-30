/**
 * Luật tên đăng nhập / mật khẩu khi admin tạo / đặt lại tài khoản (form Người dùng).
 * Không áp dụng trên màn Đăng nhập — login chỉ kiểm tra không trống.
 *
 * Khớp backend UserRequest / PasswordPolicy:
 * - Username: 3–60, chữ không dấu / số / . _ - (không bắt buộc số hay dấu)
 * - Mật khẩu: 8–72 ký tự in được (ASCII), khuyến nghị có số
 */

const USERNAME_ALLOWED = /^[A-Za-z0-9._-]+$/;
/** Ký tự in được ASCII, không khoảng trắng (0x21–0x7E). */
const PASSWORD_ALLOWED = /^[\x21-\x7E]+$/;
const HAS_DIGIT = /\d/;
const USERNAME_MIN = 3;
const USERNAME_MAX = 60;
const PASSWORD_MIN = 8;
const PASSWORD_MAX = 72;

export interface CredentialRule {
  label: string;
  test: (value: string) => boolean;
}

/** Danh sách yêu cầu hiện ra khi đang gõ (đạt → tick xanh). */
export const USERNAME_RULES: CredentialRule[] = [
  {
    label: `Từ ${USERNAME_MIN} đến ${USERNAME_MAX} ký tự`,
    test: (v) => {
      const n = v.trim().length;
      return n >= USERNAME_MIN && n <= USERNAME_MAX;
    },
  },
  {
    label: 'Chỉ chữ không dấu, số và . _ -',
    test: (v) => !v.trim() || USERNAME_ALLOWED.test(v.trim()),
  },
];

export const PASSWORD_RULES: CredentialRule[] = [
  {
    label: `Từ ${PASSWORD_MIN} đến ${PASSWORD_MAX} ký tự`,
    test: (v) => v.length >= PASSWORD_MIN && v.length <= PASSWORD_MAX,
  },
  { label: 'Có ít nhất 1 chữ số', test: (v) => HAS_DIGIT.test(v) },
];

/** Lỗi đầu tiên của tên đăng nhập (đã bỏ khoảng trắng đầu/cuối), hoặc undefined nếu hợp lệ. */
export function usernameError(raw: string): string | undefined {
  const value = raw.trim();
  if (!value) return 'Vui lòng nhập tên đăng nhập';
  if (!USERNAME_ALLOWED.test(value)) return 'Chỉ dùng chữ không dấu, số và các dấu . _ -';
  if (value.length < USERNAME_MIN || value.length > USERNAME_MAX) {
    return `Tên đăng nhập từ ${USERNAME_MIN} đến ${USERNAME_MAX} ký tự`;
  }
  return undefined;
}

/** Lỗi đầu tiên của mật khẩu (giữ nguyên như người dùng gõ), hoặc undefined nếu hợp lệ. */
export function passwordError(value: string): string | undefined {
  if (!value) return 'Vui lòng nhập mật khẩu';
  if (/\s/.test(value)) return 'Mật khẩu không được chứa khoảng trắng';
  if (!PASSWORD_ALLOWED.test(value)) return 'Mật khẩu chỉ dùng chữ, số và ký tự đặc biệt thông dụng';
  if (value.length < PASSWORD_MIN || value.length > PASSWORD_MAX) {
    return `Mật khẩu từ ${PASSWORD_MIN} đến ${PASSWORD_MAX} ký tự`;
  }
  if (!HAS_DIGIT.test(value)) return 'Mật khẩu phải có ít nhất 1 chữ số';
  return undefined;
}
