import { Outlet } from 'react-router-dom'
import Header from '@/components/storefront/Header/Header'
import Footer from '@/components/storefront/Footer/Footer'
import { useCustomerRealtime } from '@/hooks/useCustomerRealtime'

/** Layout bán hàng: Header + nội dung trang + Footer */
export default function StorefrontLayout() {
  useCustomerRealtime()
  return (
    <div className="storefront-layout">
      <Header />
      <main>
        <Outlet />
      </main>
      <Footer />
    </div>
  )
}
