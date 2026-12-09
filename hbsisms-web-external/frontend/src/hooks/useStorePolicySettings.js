import { useMemo } from 'react'
import { policySettingsApi } from '@/api/policySettings'
import { DEFAULT_POLICY_SETTINGS } from '@/content/storePolicies'
import { useAsync } from '@/hooks/useAsync'

/**
 * Tải snapshot chính sách; lỗi / đang tải → dùng DEFAULT_POLICY_SETTINGS.
 */
export function useStorePolicySettings() {
  const { data, loading, error, reload } = useAsync((signal) => policySettingsApi.get(signal), [])
  const settings = useMemo(() => data ?? DEFAULT_POLICY_SETTINGS, [data])
  return { settings, loading, error, reload }
}
