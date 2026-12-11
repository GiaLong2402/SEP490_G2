import { useEffect, useMemo, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import PageBanner from '@/components/storefront/PageBanner/PageBanner'
import { ROUTES } from '@/constants/routes'
import { POLICY_ANCHORS, buildStorePolicySections } from '@/content/storePolicies'
import { useStorePolicySettings } from '@/hooks/useStorePolicySettings'
import './PolicyPage.css'

function rowTone(row) {
  const joined = row.join(' ').toLowerCase()
  if (joined.includes('freeship')) return 'free'
  if (joined.includes('nhà xe') || joined.includes('báo giá nhà xe')) return 'bus'
  return null
}

/** Render `**text**` → <strong>text</strong> trong đoạn chính sách. */
function richText(text) {
  if (text == null || text === '') return text
  const parts = String(text).split(/(\*\*[^*]+\*\*)/g)
  return parts.map((part, i) => {
    if (part.startsWith('**') && part.endsWith('**') && part.length > 4) {
      return <strong key={i}>{part.slice(2, -2)}</strong>
    }
    return part
  })
}

function PolicyTable({ table }) {
  if (!table?.headers?.length) return null
  const isPrice = table.caption === 'Bảng Giá'
  return (
    <div className={`policy-page__table-wrap${isPrice ? ' policy-page__table-wrap--price' : ''}`}>
      {table.caption ? (
        <div className="policy-page__table-head">
          <p className="policy-page__table-caption">{table.caption}</p>
          {isPrice ? (
            <p className="policy-page__table-hint">Phí tham chiếu theo khoảng cách từ cửa hàng</p>
          ) : null}
        </div>
      ) : null}
      <div className="policy-page__table-scroll">
        <table className="policy-page__table">
          <thead>
            <tr>
              {table.headers.map((h) => (
                <th key={h}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {table.rows.map((row) => {
              const tone = isPrice ? rowTone(row) : null
              return (
                <tr
                  key={row.join('|').slice(0, 64)}
                  className={tone ? `policy-page__row--${tone}` : undefined}
                >
                  {row.map((cell, i) => (
                    <td key={`${row[0]}-${i}`}>{cell}</td>
                  ))}
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
    </div>
  )
}

export default function PolicyPage() {
  const { hash } = useLocation()
  const { settings, loading } = useStorePolicySettings()
  const sections = useMemo(() => buildStorePolicySections(settings), [settings])
  const [activeId, setActiveId] = useState(sections[0]?.id ?? '')

  useEffect(() => {
    if (!hash || loading) return
    const id = hash.replace(/^#/, '')
    const el = document.getElementById(id)
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'start' })
      setActiveId(id)
    }
  }, [hash, loading, sections])

  useEffect(() => {
    if (loading || !sections.length) return
    const nodes = sections
      .map((s) => document.getElementById(s.id))
      .filter(Boolean)
    if (!nodes.length) return

    const observer = new IntersectionObserver(
      (entries) => {
        const visible = entries
          .filter((e) => e.isIntersecting)
          .sort((a, b) => b.intersectionRatio - a.intersectionRatio)
        if (visible[0]?.target?.id) setActiveId(visible[0].target.id)
      },
      { rootMargin: '-20% 0px -55% 0px', threshold: [0.15, 0.4, 0.7] },
    )
    nodes.forEach((n) => observer.observe(n))
    return () => observer.disconnect()
  }, [loading, sections])

  return (
    <div className="policy-page">
      <PageBanner
        title="Chính sách cửa hàng"
        breadcrumbs={[
          { label: 'Trang chủ', to: ROUTES.HOME },
          { label: 'Chính sách cửa hàng' },
        ]}
      />

      <div className="container policy-page__body">
        <aside className="policy-page__intro" aria-label="Tóm tắt">
          <p className="policy-page__brand">Hải sản Hòa Bình</p>
          <p className="policy-page__lead">
            Đặt hàng, giao theo khoảng cách, đặt cọc, hủy đơn và bảo mật — áp dụng khi bạn dùng
            website Hòa Bình.
          </p>
          <ul className="policy-page__highlights">
            <li>Freeship giao gần theo cấu hình cửa hàng</li>
            <li>Phí ship rõ theo từng khoảng km</li>
            <li>Cọc &amp; thanh toán minh bạch trên đơn</li>
          </ul>
        </aside>

        <div className="policy-page__layout">
          <nav className="policy-page__toc" aria-label="Mục lục chính sách">
            <p className="policy-page__toc-title">Mục lục</p>
            <ol className="policy-page__toc-list">
              {sections.map((s, i) => (
                <li key={s.id}>
                  <a
                    href={`#${s.id}`}
                    className={activeId === s.id ? 'is-active' : undefined}
                    aria-current={activeId === s.id ? 'location' : undefined}
                  >
                    <span className="policy-page__toc-num">{String(i + 1).padStart(2, '0')}</span>
                    <span>{s.title}</span>
                  </a>
                </li>
              ))}
            </ol>
          </nav>

          <div className="policy-page__sections">
            {sections.map((section, index) => {
              const tables = section.tables?.length
                ? section.tables
                : section.table
                  ? [section.table]
                  : []
              const isDelivery = section.id === POLICY_ANCHORS.delivery
              const isContact = section.id === POLICY_ANCHORS.contact
              return (
                <section
                  key={section.id}
                  id={section.id}
                  className={`policy-page__section${isDelivery ? ' policy-page__section--delivery' : ''}${isContact ? ' policy-page__section--contact' : ''}`}
                  style={{ '--policy-i': index }}
                >
                  <header className="policy-page__section-head">
                    <span className="policy-page__section-num" aria-hidden="true">
                      {String(index + 1).padStart(2, '0')}
                    </span>
                    <h2>{section.title}</h2>
                  </header>
                  {section.paragraphs?.map((p) => (
                    <p key={p.slice(0, 48)}>{richText(p)}</p>
                  ))}
                  {section.bullets?.length > 0 && (
                    <ul className="policy-page__bullets">
                      {section.bullets.map((b) => (
                        <li key={b.slice(0, 48)}>{richText(b)}</li>
                      ))}
                    </ul>
                  )}
                  {tables.map((t, i) => (
                    <PolicyTable key={`${section.id}-t${i}`} table={t} />
                  ))}
                  {isContact && (
                    <Link to={ROUTES.CONTACT} className="policy-page__cta">
                      Mở trang Liên hệ
                      <span aria-hidden="true">→</span>
                    </Link>
                  )}
                </section>
              )
            })}

            <p className="policy-page__footnote">
              Số km, % cọc và bảng phí lấy từ cài đặt cửa hàng; Chủ có thể chỉnh và trang này cập
              nhật theo.
            </p>
          </div>
        </div>
      </div>
    </div>
  )
}
