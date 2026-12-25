import { useState } from 'react'
import { NavLink, Navigate, Outlet, useLocation, useNavigate, Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { api } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { cn, Button } from './ui'
import { label } from '../lib/format'

interface NavItem {
  to: string
  text: string
  any: string[]
}
const SECTIONS: { title: string; items: NavItem[] }[] = [
  { title: 'Overview', items: [{ to: '/', text: 'Dashboard', any: [] }, { to: '/approvals', text: 'Approvals', any: ['APPROVAL_DECIDE'] }, { to: '/reports', text: 'Reports', any: ['ANALYTICS_READ'] }] },
  { title: 'Procurement', items: [
    { to: '/requisitions', text: 'Requisitions', any: ['REQ_READ', 'REQ_CREATE', 'REQ_READ_ALL'] },
    { to: '/purchase-orders', text: 'Purchase orders', any: ['PO_READ'] },
    { to: '/suppliers', text: 'Suppliers', any: ['SUPPLIER_READ'] },
  ] },
  { title: 'Warehouse', items: [
    { to: '/products', text: 'Products', any: ['PRODUCT_READ'] },
    { to: '/stock', text: 'Stock', any: ['STOCK_READ'] },
    { to: '/warehouses', text: 'Warehouses', any: ['WAREHOUSE_READ'] },
    { to: '/receipts', text: 'Goods receipts', any: ['GOODS_READ'] },
  ] },
  { title: 'Finance', items: [{ to: '/invoices', text: 'Invoices', any: ['INVOICE_READ'] }, { to: '/payments', text: 'Payments', any: ['INVOICE_PAY'] }, { to: '/budgets', text: 'Budgets', any: ['BUDGET_MANAGE', 'ANALYTICS_READ'] }] },
  { title: 'Administration', items: [
    { to: '/platform', text: 'Organizations', any: ['PLATFORM_MANAGE'] },
    { to: '/audit', text: 'Audit log', any: ['AUDIT_READ'] },
    { to: '/settings/organization', text: 'Organization', any: ['ORG_READ'] },
    { to: '/settings/users', text: 'Users', any: ['USER_READ'] },
    { to: '/settings/workflow', text: 'Workflows', any: ['WORKFLOW_MANAGE'] },
    { to: '/settings/integrations', text: 'Integrations', any: ['INTEGRATION_MANAGE'] },
  ] },
]

function Bell() {
  const q = useQuery({ queryKey: ['notifications', 'unread'], queryFn: () => api<{ count: number }>('/api/v1/notifications/unread-count'), refetchInterval: 30_000 })
  const n = q.data?.count ?? 0
  return (
    <Link to="/notifications" aria-label={`Notifications, ${n} unread`} className="relative rounded-md p-2 hover:bg-slate-100">
      <span aria-hidden>🔔</span>
      {n > 0 && <span className="absolute -right-0.5 -top-0.5 rounded-full bg-red-600 px-1.5 text-[10px] font-semibold text-white">{n > 99 ? '99+' : n}</span>}
    </Link>
  )
}

export function Layout() {
  const { user, can, logout } = useAuth()
  const nav = useNavigate()
  const loc = useLocation()
  const [open, setOpen] = useState(false)
  if (!user) return null
  return (
    <div className="flex min-h-screen">
      <aside className={cn('fixed inset-y-0 left-0 z-20 w-60 shrink-0 overflow-y-auto border-r border-slate-200 bg-white p-3 lg:static', open ? 'block' : 'hidden lg:block')}>
        <Link to="/" className="mb-4 block px-2 text-lg font-bold tracking-tight text-indigo-700">ORBIS</Link>
        <nav aria-label="Main">
          {SECTIONS.map((s) => {
            const items = s.items.filter((i) => i.any.length === 0 || i.any.some(can))
            if (!items.length) return null
            return (
              <div key={s.title} className="mb-4">
                <p className="px-2 pb-1 text-[11px] font-semibold uppercase tracking-wider text-slate-400">{s.title}</p>
                {items.map((i) => (
                  <NavLink key={i.to} to={i.to} end={i.to === '/'} onClick={() => setOpen(false)} className={({ isActive }) => cn('block rounded-md px-2 py-1.5 text-sm', isActive ? 'bg-indigo-50 font-medium text-indigo-700' : 'text-slate-700 hover:bg-slate-100')}>
                    {i.text}
                  </NavLink>
                ))}
              </div>
            )
          })}
        </nav>
      </aside>
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex items-center justify-between gap-3 border-b border-slate-200 bg-white px-4 py-2">
          <Button variant="ghost" className="lg:hidden" aria-label="Toggle navigation" onClick={() => setOpen((o) => !o)}>☰</Button>
          <div className="ml-auto flex items-center gap-3">
            <Bell />
            <Link to="/account" className="rounded-md px-1 text-right text-xs leading-tight hover:bg-slate-100" title="My account">
              <p className="font-medium text-slate-900">{user.fullName}</p>
              <p className="text-slate-500">{user.roles.map(label).join(', ')}</p>
            </Link>
            <Button variant="secondary" onClick={() => logout().then(() => nav('/login'))}>Sign out</Button>
          </div>
        </header>
        {user.mfaSetupRequired && (
          <div role="alert" className="border-b border-red-200 bg-red-50 px-4 py-2 text-sm text-red-900">
            Your organization requires two-step sign-in. Set it up below to continue using ORBIS.
          </div>
        )}
        {!user.emailVerified && (
          <div role="status" className="border-b border-amber-200 bg-amber-50 px-4 py-2 text-sm text-amber-900">
            Please confirm your e-mail address with the link we sent you. <Link className="font-medium underline" to="/account">Resend or manage</Link>
          </div>
        )}
        <main className="mx-auto w-full max-w-7xl flex-1 p-4 lg:p-6">
          {user.mfaSetupRequired && loc.pathname !== '/account' ? <Navigate to="/account" replace /> : <Outlet />}
        </main>
      </div>
    </div>
  )
}
