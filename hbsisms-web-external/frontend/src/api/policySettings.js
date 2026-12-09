import { api } from './client'
import { normalizePolicySettings } from '@/content/storePolicies'

/**
 * Snapshot chính sách công khai (guest OK).
 * GET /storefront/policy-settings
 */
export const policySettingsApi = {
  async get(signal) {
    const raw = await api.get('/storefront/policy-settings', null, signal)
    return normalizePolicySettings(raw)
  },
}
