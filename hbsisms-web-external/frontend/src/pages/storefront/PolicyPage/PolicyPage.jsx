import { useEffect } from 'react'
import { Link, useLocation } from 'react-router-dom'
import Breadcrumbs from '@/components/storefront/Breadcrumbs/Breadcrumbs'
import { ROUTES } from '@/constants/routes'
import { STORE_POLICY_SECTIONS, POLICY_ANCHORS } from '@/content/storePolicies'
import './PolicyPage.css'

export default function PolicyPage() {
  const { hash } = useLocation()

  useEffect(() => {
    if (!hash) return
    const id = hash.replace(/^#/, '')
    const el = document.getElementById(id)
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'start' })
    }
  }, [hash])

  return (
    <div className="policy-page container">
      <Breadcrumbs
        items={[
          { label: 'Trang chủ', to: ROUTES.HOME },
          { label: 'Chính sách cửa hàng' },
        ]}
      />

      <header className="policy-page__hero">
        <p className="policy-page__kicker">Hải sản Hòa Bình</p>
        <h1>Chính sách cửa hàng</h1>
        <p className="policy-page__lead">
          Đặt hàng, giao hàng theo khoảng cách, đặt cọc, hủy đơn và bảo mật — áp dụng khi
          bạn dùng website Hòa Bình.
        </p>
      </header>

      <nav className="policy-page__toc" aria-label="Mục lục chính sách">
        {STORE_POLICY_SECTIONS.map((s) => (
          <a key={s.id} href={`#${s.id}`}>
            {s.title}
          </a>
        ))}
      </nav>

      <div className="policy-page__sections">
        {STORE_POLICY_SECTIONS.map((section) => (
          <section key={section.id} id={section.id} className="policy-page__section">
            <h2>{section.title}</h2>
            {section.paragraphs?.map((p) => (
              <p key={p.slice(0, 48)}>{p}</p>
            ))}
            {section.bullets?.length > 0 && (
              <ul>
                {section.bullets.map((b) => (
                  <li key={b.slice(0, 48)}>{b}</li>
                ))}
              </ul>
            )}
            {section.table && (
              <div className="policy-page__table-wrap">
                <table className="policy-page__table">
                  <thead>
                    <tr>
                      {section.table.headers.map((h) => (
                        <th key={h}>{h}</th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {section.table.rows.map((row) => (
                      <tr key={row.join('|').slice(0, 64)}>
                        {row.map((cell, i) => (
                          <td key={`${row[0]}-${i}`}>{cell}</td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            {section.id === POLICY_ANCHORS.contact && (
              <p>
                <Link to={ROUTES.CONTACT}>Mở trang Liên hệ →</Link>
              </p>
            )}
          </section>
        ))}
      </div>

      <p className="policy-page__footnote">
        Chính sách mô tả cách Hòa Bình đang vận hành; một số ngưỡng kỹ thuật trên hệ thống
        có thể được Chủ chỉnh để khớp.
      </p>
    </div>
  )
}
