import { BrowserRouter, Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom'
import { useEffect } from 'react'
import { SessionProvider, useSession } from './components/Session'
import { ToastProvider } from './components/Toast'
import ErrorBoundary from './components/ErrorBoundary'
import Layout from './components/Layout'
import { takeNext } from './loginNext'
import Home from './pages/Home'
import Send from './pages/Send'
import Done from './pages/Done'
import Songs from './pages/Songs'
import Letter from './pages/Letter'
import Login from './pages/Login'
import SignupConfirm from './pages/SignupConfirm'
import DevLogin from './pages/DevLogin'
import Report from './pages/Report'
import { Privacy, ReportGuide, Terms } from './pages/Policy'
import Unsubscribe from './pages/Unsubscribe'
import ErrorPage from './pages/ErrorPage'
import MyBoxes from './pages/MyBoxes'
import BoxNew from './pages/BoxNew'
import Inbox from './pages/Inbox'
import Notifications from './pages/Notifications'
import AccountDelete from './pages/AccountDelete'
import AdminDashboard from './pages/admin/Dashboard'
import AdminReports from './pages/admin/Reports'
import AdminLetter from './pages/admin/LetterDetail'
import AdminOutbox from './pages/admin/Outbox'
import AdminJobs from './pages/admin/Jobs'
import AdminMetrics from './pages/admin/Metrics'
import AdminBox from './pages/admin/BoxDetail'
import AdminBans from './pages/admin/Bans'

type ServerError = { status: number; message: string; path: string }

/**
 * 서버가 오류 상태(404·410 등)로 내려준 화면이면 그 안내를 보여 준다. 메타는 처음 한 번 읽고 지우며,
 * 처음 연 주소에서만 오류 화면을 그린다. 그래야 '처음으로'·로고·로그인 링크로 옮겨 가면 원래 화면이 나온다.
 */
function readServerError(): ServerError | null {
  const statusMeta = document.querySelector('meta[name="ml-status"]')
  const messageMeta = document.querySelector('meta[name="ml-message"]')
  const status = Number(statusMeta?.getAttribute('content') || 0)
  const message = messageMeta?.getAttribute('content') || ''
  statusMeta?.remove()
  messageMeta?.remove()
  if (!status || status < 400) return null
  return { status, message, path: window.location.pathname }
}

const SERVER_ERROR = readServerError()

function RequireMember({ children }: { children: React.ReactElement }) {
  const { session, loading } = useSession()
  const location = useLocation()
  if (loading) return null
  if (!session?.me) return <Navigate to={`/login?next=${encodeURIComponent(location.pathname + location.search)}`} replace />
  return children
}

function RequireAdmin({ children }: { children: React.ReactElement }) {
  const { session, loading } = useSession()
  if (loading) return null
  if (!session?.me?.admin) return <ErrorPage status={403} />
  return children
}

function ScrollToTop() {
  const { pathname } = useLocation()
  useEffect(() => {
    window.scrollTo(0, 0)
  }, [pathname])
  return null
}

/** 소셜 로그인은 서버를 거쳐 /me 로 돌아온다. 로그인 화면에서 두었던 next 가 있으면 그리로 옮긴다. */
function AfterLogin() {
  const { session } = useSession()
  const { pathname } = useLocation()
  const navigate = useNavigate()
  const memberId = session?.me?.memberId
  useEffect(() => {
    if (!memberId) return
    const next = takeNext()
    if (next && pathname === '/me' && next !== '/me') navigate(next, { replace: true })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [memberId])
  return null
}

export default function App() {
  return (
    <ErrorBoundary>
      <SessionProvider>
        <ToastProvider>
          <BrowserRouter>
            <ScrollToTop />
            <AfterLogin />
            <AppRoutes />
          </BrowserRouter>
        </ToastProvider>
      </SessionProvider>
    </ErrorBoundary>
  )
}

function AppRoutes() {
  const { pathname } = useLocation()
  const error = SERVER_ERROR && SERVER_ERROR.path === pathname ? SERVER_ERROR : null
  return (
    <Routes>
      <Route element={<Layout />}>
        {error ? (
          <Route path="*" element={<ErrorPage status={error.status} message={error.message} />} />
        ) : (
          <>
            <Route path="/" element={<Home />} />
            <Route path="/b/:slug" element={<Send />} />
            <Route path="/b/:slug/send" element={<RedirectToBox />} />
            <Route path="/b/:slug/done" element={<Done />} />
            <Route path="/b/:slug/songs" element={<Songs />} />
            <Route path="/b/:slug/l/:publicId" element={<Letter />} />
            <Route path="/login" element={<Login />} />
            <Route path="/signup/confirm" element={<SignupConfirm />} />
            <Route path="/dev/login" element={<DevLogin />} />
            <Route path="/report" element={<Report />} />
            <Route path="/p/terms" element={<Terms />} />
            <Route path="/p/privacy" element={<Privacy />} />
            <Route path="/p/report" element={<ReportGuide />} />
            <Route path="/n/unsubscribe/:token" element={<Unsubscribe />} />
            <Route path="/me" element={<RequireMember><MyBoxes /></RequireMember>} />
            <Route path="/me/boxes/new" element={<RequireMember><BoxNew /></RequireMember>} />
            <Route path="/me/boxes/:id" element={<RequireMember><Inbox /></RequireMember>} />
            <Route path="/me/settings" element={<Navigate to="/me/settings/notifications" replace />} />
            <Route path="/me/settings/notifications" element={<RequireMember><Notifications /></RequireMember>} />
            <Route path="/me/account/delete" element={<RequireMember><AccountDelete /></RequireMember>} />
            <Route path="/admin" element={<RequireAdmin><AdminDashboard /></RequireAdmin>} />
            <Route path="/admin/reports" element={<RequireAdmin><AdminReports /></RequireAdmin>} />
            <Route path="/admin/letters/:publicId" element={<RequireAdmin><AdminLetter /></RequireAdmin>} />
            <Route path="/admin/boxes/:slug" element={<RequireAdmin><AdminBox /></RequireAdmin>} />
            <Route path="/admin/bans" element={<RequireAdmin><AdminBans /></RequireAdmin>} />
            <Route path="/admin/outbox" element={<RequireAdmin><AdminOutbox /></RequireAdmin>} />
            <Route path="/admin/jobs" element={<RequireAdmin><AdminJobs /></RequireAdmin>} />
            <Route path="/admin/metrics" element={<RequireAdmin><AdminMetrics /></RequireAdmin>} />
            <Route path="*" element={<ErrorPage status={404} />} />
          </>
        )}
      </Route>
    </Routes>
  )
}

function RedirectToBox() {
  const { pathname } = useLocation()
  return <Navigate to={pathname.replace(/\/send$/, '')} replace />
}
