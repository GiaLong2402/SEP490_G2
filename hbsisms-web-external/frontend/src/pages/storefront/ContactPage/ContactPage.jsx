import Breadcrumbs from '@/components/storefront/Breadcrumbs/Breadcrumbs'
import { ROUTES } from '@/constants/routes'
import { storePhoneHref } from '@/content/storePolicies'
import { useStorePolicySettings } from '@/hooks/useStorePolicySettings'

export default function ContactPage() {
  const { settings: store } = useStorePolicySettings()
  return (
    <div className="simple-page container">
      <Breadcrumbs
        items={[
          { label: 'Trang chủ', to: ROUTES.HOME },
          { label: 'Liên hệ' },
        ]}
      />
      <h1>Liên hệ</h1>
      <div className="simple-page__card">
        <p><strong>{store.storeName}</strong></p>
        <p><strong>Địa chỉ:</strong> {store.storeAddress}</p>
        {store.storePhone && (
          <p>
            <strong>Điện thoại:</strong> <a href={storePhoneHref(store.storePhone)}>{store.storePhone}</a>
          </p>
        )}
        {store.storeOpeningHours && <p><strong>Giờ mở cửa:</strong> {store.storeOpeningHours}</p>}
        <p><strong>Hỗ trợ:</strong> Đặt hàng qua website hoặc liên hệ cửa hàng khi cần tư vấn số lượng lớn.</p>
      </div>
    </div>
  )
}
