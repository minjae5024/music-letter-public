import { NavLink } from 'react-router-dom'

const ITEMS = [
  ['/admin', '대시보드'],
  ['/admin/reports', '신고'],
  ['/admin/bans', '차단'],
  ['/admin/outbox', '알림'],
  ['/admin/jobs', '잡'],
  ['/admin/metrics', '지표'],
]

export default function AdminNav() {
  return (
    <nav className="tabs" aria-label="관리 메뉴">
      {ITEMS.map(([to, label]) => (
        <NavLink key={to} to={to} end className={({ isActive }) => (isActive ? 'on' : '')}>
          {label}
        </NavLink>
      ))}
    </nav>
  )
}
