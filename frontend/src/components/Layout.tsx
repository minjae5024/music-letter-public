import { useEffect } from 'react'
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom'
import { Music2 } from 'lucide-react'
import { useSession } from './Session'
import { useToast } from './Toast'
import { Sky } from './Artwork'
import Head from './Head'
import AnalyticsConsent from './AnalyticsConsent'
import { openConsent } from '../analytics'
import { api } from '../api'
import { errorText, noticeText } from '../notices'

/** 모든 화면의 뼈대: 밤하늘, 머리, 본문, 바닥. 바닥은 내용이 짧아도 화면 아래에 붙는다. */
export default function Layout() {
  const { session } = useSession()
  const { toast } = useToast()
  const location = useLocation()
  const me = session?.me ?? null

  // 서버가 ?notice= / ?error= 로 돌려보낸 결과 코드를 정해진 문구의 토스트로 보여 주고 주소에서 지운다.
  // 주소에 적힌 문장은 그대로 띄우지 않고, 표에 없는 코드는 무시한다(notices.ts).
  useEffect(() => {
    const params = new URLSearchParams(location.search)
    if (params.has('notice') || params.has('error')) {
      const notice = noticeText(params.get('notice'))
      const error = errorText(params.get('error'))
      if (notice) toast(notice)
      if (error) toast(error, 'err')
      params.delete('notice')
      params.delete('error')
      const q = params.toString()
      window.history.replaceState(window.history.state, '', location.pathname + (q ? `?${q}` : ''))
    }
    if (params.get('bye') !== null) {
      toast('로그아웃했어요.')
      window.history.replaceState(window.history.state, '', location.pathname)
    }
  }, [location.pathname, location.search, toast])

  async function logout() {
    try {
      await api('/logout', { method: 'POST' })
    } catch {
      // 로그아웃 응답은 리다이렉트라 JSON 이 아니다.
    }
    window.location.assign('/?bye')
  }

  const isAdmin = location.pathname.startsWith('/admin')

  return (
    <div className="app">
      <Head />
      <Sky />
      <header className="topbar">
        <div className={`wrap bar${isAdmin ? ' wrap-wide' : ''}`}>
          <Link className="brand" to="/" aria-label="Music Letter 처음으로">
            <Music2 size={20} />
            <span>
              musicletter<span className="dot">.</span>
            </span>
          </Link>
          <nav className="topnav" aria-label="주 메뉴">
            {me ? (
              <>
                <NavLink to="/me" className={({ isActive }) => `navlink${isActive ? ' on' : ''}`}>
                  내 뮤직박스
                </NavLink>
                {me.admin && (
                  <NavLink to="/admin" className={({ isActive }) => `navlink${isActive ? ' on' : ''}`}>
                    관리
                  </NavLink>
                )}
                <button type="button" className="navlink" onClick={logout}>
                  로그아웃
                </button>
              </>
            ) : (
              <NavLink to="/login" className={({ isActive }) => `navlink${isActive ? ' on' : ''}`}>
                로그인
              </NavLink>
            )}
          </nav>
        </div>
      </header>
      <main>
        <Outlet />
      </main>
      <footer className="site-foot">
        <div className={`wrap inner${isAdmin ? ' wrap-wide' : ''}`}>
          <span className="wordmark">
            {/* 글자와 점을 한 칸에 묶어야 flex 간격이 점 앞에 끼지 않는다. */}
            <span>
              musicletter<span className="accent">.</span>
            </span>
            <small>a little song, a little connection.</small>
          </span>
          <nav aria-label="정책">
            <Link to="/p/terms">이용약관</Link>
            <Link to="/p/privacy">
              <strong>개인정보처리방침</strong>
            </Link>
            <Link to="/p/report">신고 안내</Link>
            {session?.site.donationUrl && (
              <a href={session.site.donationUrl} target="_blank" rel="noopener">
                후원
              </a>
            )}
            {session?.site.gaId && !isAdmin && (
              <button type="button" className="link-button" onClick={openConsent}>
                방문 통계 설정
              </button>
            )}
            {session?.site.contactEmail && <a href={`mailto:${session.site.contactEmail}`}>{session.site.contactEmail}</a>}
          </nav>
        </div>
      </footer>
      <AnalyticsConsent />
    </div>
  )
}
