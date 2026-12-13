import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Navigate } from 'react-router-dom';
import { setUnauthorizedHandler, tokenStore } from '@/shared/api/client';
import type { Permission } from '@/shared/domain/enums';
import { PageLoading } from '@/shared/ui';
import { authApi } from './api';
import { homePathForRole } from './homePath';
import { assertInternalStaff, isCustomerRole, STAFF_ONLY_MESSAGE } from './staffGuard';
import type { CurrentUser, LoginRequest, OtpLoginRequest } from './types';

interface AuthValue {
  user: CurrentUser | null;
  loading: boolean;
  /** Vừa đăng nhập xong (không tính tải lại trang): AppLayout chạy màn chào một lần. */
  justLoggedIn: boolean;
  endLoginIntro: () => void;
  login: (body: LoginRequest) => Promise<CurrentUser>;
  loginWithOtp: (body: OtpLoginRequest) => Promise<CurrentUser>;
  logout: () => void;
  can: (permission?: Permission | Permission[]) => boolean;
}

const AuthContext = createContext<AuthValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [user, setUser] = useState<CurrentUser | null>(null);
  const [loading, setLoading] = useState(!!tokenStore.get());
  const [justLoggedIn, setJustLoggedIn] = useState(false);
  const endLoginIntro = useCallback(() => setJustLoggedIn(false), []);

  const clearSession = useCallback(() => {
    tokenStore.set(null);
    setUser(null);
    setJustLoggedIn(false);
    queryClient.clear();
  }, [queryClient]);

  const acceptStaffSession = useCallback(
    (result: { token: string; user: CurrentUser }) => {
      tokenStore.set(result.token);
      try {
        assertInternalStaff(result.user);
      } catch (err) {
        authApi.logout().catch(() => {});
        clearSession();
        throw err;
      }
      setUser(result.user);
      setJustLoggedIn(true);
      return result.user;
    },
    [clearSession],
  );

  useEffect(() => {
    setUnauthorizedHandler(clearSession);
    if (!tokenStore.get()) {
      setLoading(false);
      return;
    }
    authApi
      .me()
      .then((me) => {
        if (isCustomerRole(me.roleCode)) {
          authApi.logout().catch(() => {});
          clearSession();
          return;
        }
        setUser(me);
      })
      .catch(() => clearSession())
      .finally(() => setLoading(false));
  }, [clearSession]);

  const value = useMemo<AuthValue>(
    () => ({
      user,
      loading,
      justLoggedIn,
      endLoginIntro,
      login: async (body) => acceptStaffSession(await authApi.login(body)),
      loginWithOtp: async (body) => acceptStaffSession(await authApi.loginOtp(body)),
      logout: () => {
        authApi.logout().catch(() => {});
        clearSession();
      },
      can: (permission) => {
        if (!permission) return true;
        const needed = Array.isArray(permission) ? permission : [permission];
        return needed.some((p) => user?.permissions.includes(p));
      },
    }),
    [user, loading, justLoggedIn, endLoginIntro, clearSession, acceptStaffSession],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth phải nằm trong AuthProvider');
  return ctx;
}

export function RequireAuth({ children }: { children: ReactNode }) {
  const { user, loading, logout } = useAuth();

  useEffect(() => {
    if (user && isCustomerRole(user.roleCode)) {
      logout();
    }
  }, [user, logout]);

  if (loading) {
    return (
      <div className="p-6">
        <PageLoading />
      </div>
    );
  }
  if (!user || isCustomerRole(user.roleCode)) {
    return <Navigate to="/login" replace />;
  }
  return <>{children}</>;
}

export function RequirePermission({ permission, children }: { permission?: Permission | Permission[]; children: ReactNode }) {
  const { can, user } = useAuth();
  if (can(permission)) return <>{children}</>;
  // Role không có quyền (vd. sale mở /admin/audit) → về trang mặc định của role.
  return <Navigate to={homePathForRole(user?.roleCode)} replace />;
}

export { STAFF_ONLY_MESSAGE };
