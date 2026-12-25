import { lazy, Suspense, type ReactNode } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom'
import { AuthProvider, useAuth } from './auth/AuthContext'
import { Layout } from './components/Layout'
import { Spinner } from './components/ui'
import { LoginPage, RegisterPage, AcceptInvitationPage, ForgotPasswordPage, ResetPasswordPage, VerifyEmailPage } from './pages/AuthPages'
import { NotFound } from './pages/NotFound'

const Dashboard = lazy(() => import('./pages/Dashboard'))
const Account = lazy(() => import('./pages/Account'))
const Reports = lazy(() => import('./pages/Reports'))
const Approvals = lazy(() => import('./pages/Approvals'))
const Suppliers = lazy(() => import('./pages/Suppliers'))
const Requisitions = lazy(() => import('./pages/Requisitions'))
const PurchaseOrders = lazy(() => import('./pages/PurchaseOrders'))
const Inventory = lazy(() => import('./pages/Inventory'))
const Receipts = lazy(() => import('./pages/Receipts'))
const Invoices = lazy(() => import('./pages/Invoices'))
const Payments = lazy(() => import('./pages/Payments'))
const Budgets = lazy(() => import('./pages/Budgets'))
const Notifications = lazy(() => import('./pages/Notifications'))
const Audit = lazy(() => import('./pages/Audit'))
const Settings = lazy(() => import('./pages/Settings'))
const Platform = lazy(() => import('./pages/Platform'))
const Integrations = lazy(() => import('./pages/Integrations'))

/** Shared with the tests so they run with the same caching behaviour as production. */
export const QUERY_DEFAULTS = { queries: { retry: false, staleTime: 10_000, refetchOnWindowFocus: false } } as const
const queryClient = new QueryClient({
  defaultOptions: QUERY_DEFAULTS,
})

function Protected({ children }: { children: ReactNode }) {
  const { user, loading } = useAuth()
  if (loading) return <Spinner text="Signing in…" />
  return user ? <>{children}</> : <Navigate to="/login" replace />
}

/** Route guard on permission; the server enforces the same rule, this only avoids dead-end pages. */
function Needs({ any, children }: { any: string[]; children: ReactNode }) {
  const { can } = useAuth()
  return any.some(can) ? <>{children}</> : <NotFound forbidden />
}

export function AppRoutes() {
  return (
    <Suspense fallback={<Spinner />}>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/register" element={<RegisterPage />} />
        <Route path="/accept-invitation" element={<AcceptInvitationPage />} />
        <Route path="/forgot-password" element={<ForgotPasswordPage />} />
        <Route path="/reset-password" element={<ResetPasswordPage />} />
        <Route path="/verify-email" element={<VerifyEmailPage />} />
        <Route element={<Protected><Layout /></Protected>}>
          <Route index element={<Dashboard />} />
          <Route path="approvals" element={<Needs any={['APPROVAL_DECIDE']}><Approvals /></Needs>} />
          <Route path="reports" element={<Needs any={['ANALYTICS_READ']}><Reports /></Needs>} />
          <Route path="suppliers/*" element={<Needs any={['SUPPLIER_READ']}><Suppliers /></Needs>} />
          <Route path="requisitions/*" element={<Needs any={['REQ_READ', 'REQ_CREATE', 'REQ_READ_ALL']}><Requisitions /></Needs>} />
          <Route path="purchase-orders/*" element={<Needs any={['PO_READ']}><PurchaseOrders /></Needs>} />
          <Route path="products" element={<Needs any={['PRODUCT_READ']}><Inventory view="products" /></Needs>} />
          <Route path="stock" element={<Needs any={['STOCK_READ']}><Inventory view="stock" /></Needs>} />
          <Route path="warehouses" element={<Needs any={['WAREHOUSE_READ']}><Inventory view="warehouses" /></Needs>} />
          <Route path="receipts/*" element={<Needs any={['GOODS_READ']}><Receipts /></Needs>} />
          <Route path="invoices/*" element={<Needs any={['INVOICE_READ']}><Invoices /></Needs>} />
          <Route path="payments/*" element={<Needs any={['INVOICE_PAY']}><Payments /></Needs>} />
          <Route path="budgets" element={<Needs any={['BUDGET_MANAGE', 'ANALYTICS_READ']}><Budgets /></Needs>} />
          <Route path="notifications" element={<Notifications />} />
          <Route path="account" element={<Account />} />
          <Route path="audit" element={<Needs any={['AUDIT_READ']}><Audit /></Needs>} />
          <Route path="settings/organization" element={<Needs any={['ORG_READ']}><Settings tab="organization" /></Needs>} />
          <Route path="settings/users" element={<Needs any={['USER_READ']}><Settings tab="users" /></Needs>} />
          <Route path="settings/workflow" element={<Needs any={['WORKFLOW_MANAGE']}><Settings tab="workflow" /></Needs>} />
          <Route path="settings/integrations" element={<Needs any={['INTEGRATION_MANAGE']}><Integrations /></Needs>} />
          <Route path="platform" element={<Needs any={['PLATFORM_MANAGE']}><Platform /></Needs>} />
          <Route path="*" element={<NotFound />} />
        </Route>
      </Routes>
    </Suspense>
  )
}

export default function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  )
}
