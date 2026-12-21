import { useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Pencil, Plus } from 'lucide-react';
import { useAuth } from '@/features/auth';
import { useAction } from '@/shared/api/useAction';
import { PASSWORD_RULES, USERNAME_RULES, passwordError, usernameError } from '@/shared/lib/credentials';
import { dateTime } from '@/shared/lib/format';
import { isValidVietnamPhone, toVnMobile0 } from '@/shared/utils/phone';
import { Button, Card, Checkbox, Chip, DataTable, Field, FilterBar, FilterSelect, IconButton, Input, Modal, PasswordInput, RuleChecklist, PageHeader, Pagination, SearchBox, Select, useListParams, type Column } from '@/shared/ui';
import { adminApi } from '../api';
import type { UserListItem } from '../types';

const empty = { username: '', fullName: '', email: '', phone: '', roleId: '', position: '', employeeCode: '', isActive: true, password: '' };

const FULL_NAME_MAX = 160;
const EMPLOYEE_CODE_MAX = 30;
const EMPLOYEE_CODE_RE = /^[A-Za-z0-9._-]+$/;

function fullNameError(raw: string): string | undefined {
  const value = raw.trim();
  if (!value) return 'Vui lòng nhập họ tên';
  if (value.length < 2) return 'Họ tên tối thiểu 2 ký tự';
  if (value.length > FULL_NAME_MAX) return `Họ tên tối đa ${FULL_NAME_MAX} ký tự`;
  return undefined;
}

function phoneError(raw: string): string | undefined {
  const value = raw.trim();
  if (!value) return 'Vui lòng nhập số điện thoại';
  if (!isValidVietnamPhone(value)) return 'Phải là di động VN (đầu 03–09, 10 số)';
  return undefined;
}

function employeeCodeError(raw: string): string | undefined {
  const value = raw.trim();
  if (!value) return undefined;
  if (value.length > EMPLOYEE_CODE_MAX) return `Mã nhân viên tối đa ${EMPLOYEE_CODE_MAX} ký tự`;
  if (!EMPLOYEE_CODE_RE.test(value)) return 'Mã nhân viên chỉ gồm chữ, số và . _ -';
  return undefined;
}

export default function UsersPage() {
  const { user: me } = useAuth();
  const list = useListParams(['roleId'] as const);
  const query = { q: list.q, page: list.page, roleId: list.filters.roleId };
  const { data, isLoading, error, refetch } = useQuery({ queryKey: ['admin-users', query], queryFn: ({ signal }) => adminApi.users(query, signal), placeholderData: keepPreviousData });
  const roles = useQuery({ queryKey: ['admin-roles'], queryFn: adminApi.roles }).data ?? [];
  /** API chặn người không phải Quản trị viên sửa / tạo tài khoản Quản trị viên. */
  const meIsAdmin = me?.roleCode === 'admin';
  const adminRoleIds = new Set(roles.filter((r) => r.code === 'admin').map((r) => r.id));
  const assignableRoles = meIsAdmin ? roles : roles.filter((r) => !adminRoleIds.has(r.id));
  const lockedForMe = (u: UserListItem) => !meIsAdmin && u.roleId != null && adminRoleIds.has(u.roleId);
  const [editing, setEditing] = useState<UserListItem | 'new' | null>(null);
  const [form, setForm] = useState(empty);
  const [touched, setTouched] = useState(false);
  /** Ô đã rời khỏi → báo lỗi ngay ô đó, không chờ bấm Lưu. */
  const [seen, setSeen] = useState<Set<string>>(() => new Set());
  const see = (id: string) => setSeen((prev) => (prev.has(id) ? prev : new Set(prev).add(id)));
  const show = (id: string) => touched || seen.has(id);
  /** Ô đang gõ → hiện danh sách yêu cầu thay cho dòng lỗi. */
  const [typingIn, setTypingIn] = useState<'username' | 'password' | null>(null);
  const isNew = editing === 'new';
  /** API chặn tự khóa / tự đổi vai trò — FE khóa ô tương ứng. */
  const editingSelf = !isNew && editing != null && typeof editing === 'object' && editing.id === me?.id;

  const openForm = (user: UserListItem | 'new') => {
    setTouched(false);
    setSeen(new Set());
    setEditing(user);
    setForm(user === 'new' ? empty : { username: user.username ?? '', fullName: user.fullName, email: user.email ?? '', phone: user.phone ?? '', roleId: String(user.roleId ?? ''), position: '', employeeCode: user.employeeCode ?? '', isActive: user.isActive, password: '' });
  };
  // Tài khoản cũ (đặt trước luật mới) vẫn sửa được thông tin khác: chỉ kiểm tra luật khi tạo mới hoặc đổi tên.
  const originalUsername = !isNew && editing && typeof editing === 'object' ? (editing.username ?? '') : '';
  const usernameChanged = isNew || form.username.trim().toLowerCase() !== originalUsername.toLowerCase();
  // Đang gõ (ô có chữ, đang chọn ô) → hiện yêu cầu. Tài khoản cũ không đổi tên thì không hiện.
  const showUsernameRules = typingIn === 'username' && form.username.length > 0 && usernameChanged;
  const showPasswordRules = typingIn === 'password' && form.password.length > 0;
  const errors = {
    username: usernameChanged ? usernameError(form.username) : undefined,
    fullName: fullNameError(form.fullName),
    phone: phoneError(form.phone),
    roleId: !form.roleId ? 'Vui lòng chọn vai trò' : undefined,
    employeeCode: employeeCodeError(form.employeeCode),
    // Sửa tài khoản: để trống = giữ mật khẩu cũ.
    password: isNew || form.password ? passwordError(form.password) : undefined,
  };
  const save = useAction(
    () => {
      const body = {
        username: form.username.trim(),
        fullName: form.fullName.trim().replace(/\s+/g, ' '),
        email: form.email.trim() || null,
        phone: toVnMobile0(form.phone) || null,
        roleId: Number(form.roleId),
        position: form.position.trim() || null,
        employeeCode: form.employeeCode.trim() || null,
        isActive: form.isActive,
      };
      const password = form.password;
      if (isNew) {
        return adminApi.createUser({ ...body, password });
      }
      return adminApi.updateUser(
        (editing as UserListItem).id,
        password ? { ...body, password } : body,
      );
    },
    { success: 'Đã lưu tài khoản', onDone: () => setEditing(null) },
  );

  const columns: Column<UserListItem>[] = [
    { key: 'code', header: 'Mã NV', cell: (u) => <span className="num">{u.employeeCode ?? '—'}</span> },
    { key: 'name', header: 'Họ tên', cell: (u) => <div><div className="font-medium">{u.fullName}</div><div className="text-ink-faint">{u.username}</div></div> },
    { key: 'email', header: 'Email', cell: (u) => u.email ?? '—' },
    { key: 'role', header: 'Vai trò', cell: (u) => u.roleName ?? '—' },
    { key: 'login', header: 'Đăng nhập gần nhất', cell: (u) => dateTime(u.lastLoginAt) },
    { key: 'active', header: 'Trạng thái', cell: (u) => <Chip tone={u.isActive ? 'green' : 'neutral'}>{u.isActive ? 'Hoạt động' : 'Đã khóa'}</Chip> },
    { key: 'edit', header: '', align: 'right', cell: (u) =>
        lockedForMe(u) ? (
          <IconButton label="Chỉ Quản trị viên mới sửa được tài khoản này" disabled><Pencil size={14} /></IconButton>
        ) : (
          <IconButton label={`Sửa ${u.fullName}`} onClick={() => openForm(u)}><Pencil size={14} /></IconButton>
        ) },
  ];

  return (
    <>
      <PageHeader title="Người dùng" subtitle="Tài khoản nhân viên và vai trò" actions={<Button variant="primary" icon={<Plus size={15} />} onClick={() => openForm('new')}>Thêm tài khoản</Button>} />
      <Card flush>
        <FilterBar>
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm tên, tài khoản, email..." />
          <FilterSelect label="Vai trò" value={list.filters.roleId} onChange={(v) => list.setFilter('roleId', v)}>{roles.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}</FilterSelect>
        </FilterBar>
        <DataTable columns={columns} rows={data?.items} rowKey={(u) => u.id} loading={isLoading} error={error} onRetry={refetch} emptyText="Không có tài khoản phù hợp" />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>
      <Modal
        open={!!editing}
        title={isNew ? 'Thêm tài khoản' : 'Sửa tài khoản'}
        width="lg"
        onClose={() => setEditing(null)}
        onSubmit={() => {
          setTouched(true);
          if (!Object.values(errors).some(Boolean)) save.mutate();
        }}
        footer={<><Button onClick={() => setEditing(null)}>Hủy bỏ</Button><Button type="submit" variant="primary" loading={save.isPending}>Lưu</Button></>}
      >
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Họ tên" required error={show('fullName') ? errors.fullName : undefined}>
            <Input
              value={form.fullName}
              maxLength={FULL_NAME_MAX}
              onChange={(e) => setForm({ ...form, fullName: e.target.value })}
              onBlur={() => see('fullName')}
            />
          </Field>
          <div>
            <Field label="Tên đăng nhập" required error={show('username') && !showUsernameRules ? errors.username : undefined}>
              <Input
                autoComplete="off"
                maxLength={60}
                value={form.username}
                onChange={(e) => setForm({ ...form, username: e.target.value })}
                onFocus={() => setTypingIn('username')}
                onBlur={() => {
                  see('username');
                  setTypingIn(null);
                }}
              />
            </Field>
            {showUsernameRules && <RuleChecklist rules={USERNAME_RULES} value={form.username} />}
          </div>
          <Field label="Email">
            <Input type="email" value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} />
          </Field>
          <Field
            label="Điện thoại"
            required
            hint="SĐT đăng nhập OTP (090xxxxxxx)"
            error={show('phone') ? errors.phone : undefined}
          >
            <Input
              inputMode="tel"
              value={form.phone}
              maxLength={20}
              onChange={(e) => setForm({ ...form, phone: e.target.value })}
              onBlur={() => see('phone')}
              placeholder="090xxxxxxx"
            />
          </Field>
          <Field
            label="Vai trò"
            required
            error={show('roleId') ? errors.roleId : undefined}
            hint={editingSelf ? 'Không thể tự đổi vai trò của chính mình' : undefined}
          >
            <Select
              value={form.roleId}
              disabled={editingSelf}
              onChange={(e) => {
                setForm({ ...form, roleId: e.target.value });
                see('roleId');
              }}
              onBlur={() => see('roleId')}
            >
              <option value="">Chọn...</option>
              {assignableRoles.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}
            </Select>
          </Field>
          <Field label="Mã nhân viên" error={show('employeeCode') ? errors.employeeCode : undefined}>
            <Input
              value={form.employeeCode}
              maxLength={EMPLOYEE_CODE_MAX}
              onChange={(e) => setForm({ ...form, employeeCode: e.target.value })}
              onBlur={() => see('employeeCode')}
              placeholder="Để trống = hệ thống tự cấp"
            />
          </Field>
          <div>
            <Field
              label={isNew ? 'Mật khẩu ban đầu' : 'Đặt lại mật khẩu'}
              required={isNew}
              hint={isNew || showPasswordRules ? undefined : 'Để trống nếu giữ mật khẩu cũ'}
              error={show('password') && !showPasswordRules ? errors.password : undefined}
            >
              <PasswordInput
                autoComplete="new-password"
                maxLength={72}
                value={form.password}
                onChange={(e) => setForm({ ...form, password: e.target.value })}
                onFocus={() => setTypingIn('password')}
                onBlur={() => {
                  see('password');
                  setTypingIn(null);
                }}
                placeholder={isNew ? undefined : 'Nhập mật khẩu mới…'}
              />
            </Field>
            {showPasswordRules && <RuleChecklist rules={PASSWORD_RULES} value={form.password} />}
          </div>
          <div className="sm:col-span-2">
            <Checkbox
              label="Đang hoạt động"
              checked={form.isActive}
              disabled={editingSelf}
              onChange={(e) => setForm({ ...form, isActive: e.target.checked })}
            />
            {editingSelf ? (
              <p className="mt-1 text-small text-ink-muted">Không thể tự khóa tài khoản đang đăng nhập.</p>
            ) : (
              <p className="mt-1 text-small text-ink-muted">Bỏ chọn để khóa tài khoản (kể cả Quản trị viên khác).</p>
            )}
          </div>
        </div>
      </Modal>
    </>
  );
}
