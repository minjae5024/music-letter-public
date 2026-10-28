import { useEffect, useMemo, useState } from 'react'
import { Navigate, useSearchParams } from 'react-router-dom'
import { api, COPY_FAILED, copyText } from '../api'
import { Emblem } from '../components/Artwork'
import { useSession } from '../components/Session'
import { useToast } from '../components/Toast'
import { detectInApp, escapedOnce, externalUrl, opensExternallyByItself } from '../inapp'
import { rememberNext, safeNext } from '../loginNext'

/** 제공자 가이드가 허용하는 문구. 카카오 "카카오 로그인", 네이버 "네이버 로그인", Google "Google 계정으로 로그인". */
const SSO_LABEL: Record<string, string> = {
  kakao: '카카오 로그인',
  naver: '네이버 로그인',
  google: 'Google 계정으로 로그인',
}

/** 제공자의 공식 심볼(카카오 말풍선, 네이버 N, Google 표준색 G). 형태·색은 가이드대로 두고 크기만 CSS 로 맞춘다. */
function SsoMark({ id }: { id: string }) {
  if (id === 'kakao') {
    return (
      <svg className="sso-mark" viewBox="0 0 24 24" aria-hidden="true">
        <path
          fill="#000000"
          d="M12 3c5.799 0 10.5 3.664 10.5 8.185 0 4.52-4.701 8.184-10.5 8.184a13.5 13.5 0 0 1-1.727-.11l-4.408 2.883c-.501.265-.678.236-.472-.413l.892-3.678c-2.88-1.46-4.785-3.99-4.785-6.866C1.5 6.665 6.201 3 12 3z"
        />
      </svg>
    )
  }
  if (id === 'naver') {
    return (
      <svg className="sso-mark" viewBox="0 0 24 24" aria-hidden="true">
        <path fill="#ffffff" d="M16.273 12.845 7.376 0H0v24h7.726V11.156L16.624 24H24V0h-7.727z" />
      </svg>
    )
  }
  if (id === 'google') {
    return (
      <svg className="sso-mark" viewBox="0 0 48 48" aria-hidden="true">
        <path
          fill="#EA4335"
          d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z"
        />
        <path
          fill="#4285F4"
          d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z"
        />
        <path
          fill="#FBBC05"
          d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z"
        />
        <path
          fill="#34A853"
          d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z"
        />
      </svg>
    )
  }
  return null
}

export default function Login() {
  const { session, loading, refresh } = useSession()
  const { toast } = useToast()
  const [params] = useSearchParams()
  const next = safeNext(params.get('next'))
  const inApp = useMemo(() => detectInApp(), [])
  // 서버가 /me/** 를 로그인 화면으로 돌렸으면 열려던 주소는 서버 세션에 있다(알림 링크의 수신함, 인증 메일 링크).
  const [saved, setSaved] = useState<string | null | undefined>(inApp && !next ? undefined : null)
  useEffect(() => {
    if (saved !== undefined) return
    api<{ next: string | null }>('/api/login/next')
      .then((r) => setSaved(safeNext(r.next)))
      .catch(() => setSaved(null))
  }, [saved])
  // 앱 안에서는 로그인 뒤 가려던 곳을 기본 브라우저로 연다. 알림으로 들어온 주인은 이미 로그인된 브라우저로 넘어간다.
  const target = new URL(next ?? saved ?? '/me', window.location.origin).href
  const escapeHref = inApp ? externalUrl(inApp, target) : null
  const signedIn = Boolean(session?.me)

  useEffect(() => {
    if (loading || signedIn || saved === undefined || !inApp || !escapeHref || !opensExternallyByItself(inApp)) return
    if (!escapedOnce()) window.location.href = escapeHref
  }, [loading, signedIn, saved, inApp, escapeHref])

  if (loading) return null
  if (session?.me) return <Navigate to={next ?? '/me'} replace />
  const providers = session?.providers ?? []
  const devLogin = session?.site.devLogin ?? false

  async function copyAddress() {
    try {
      await copyText(target)
      toast('주소를 복사했어요. 브라우저에 붙여 넣어 주세요.')
    } catch {
      toast(COPY_FAILED, 'err')
    }
  }

  return (
    <div className="wrap">
      <div className="login-card stack-lg">
        <section className="hero" style={{ paddingTop: 0 }}>
          <div className="emblem" style={{ width: 170 }}>
            <Emblem />
          </div>
          <h1 style={{ fontSize: 26 }}>로그인</h1>
          <p className="lead small" style={{ marginTop: 8 }}>
            뮤직박스를 만들려면 로그인해 주세요. 노래를 보낼 때는 필요 없어요.
          </p>
        </section>
        <div className="stack">
          {params.has('error') && (
            <div className="notice err" role="alert">
              로그인하지 못했어요. 다시 시도해 주세요.
            </div>
          )}
          {inApp && (
            <div className="notice warn stack">
              <p>앱 안의 브라우저에서는 Google 로그인이 안 돼요. 기본 브라우저에서 열면 모두 쓸 수 있어요.</p>
              {escapeHref ? (
                <a className="btn btn-sm btn-primary" href={escapeHref}>
                  기본 브라우저로 열기
                </a>
              ) : (
                <>
                  <p className="small muted">오른쪽 위 ··· 를 누르고 '외부 브라우저로 열기'를 골라 주세요.</p>
                  <button type="button" className="btn btn-sm" onClick={copyAddress}>
                    주소 복사
                  </button>
                </>
              )}
            </div>
          )}
          {!session && (
            <div className="notice err" role="alert">
              <div className="row between">
                <span>로그인 정보를 불러오지 못했어요.</span>
                <button type="button" className="btn btn-xs btn-ghost" onClick={() => void refresh()}>
                  다시 시도
                </button>
              </div>
            </div>
          )}
          <div className="sso">
            {providers.map((p) =>
              inApp && p.id === 'google' ? (
                <span key={p.id} className={`${p.id} off`} aria-disabled="true">
                  <SsoMark id={p.id} />
                  <span className="sso-label">
                    {SSO_LABEL[p.id] ?? `${p.label}로 계속하기`}
                    <small>외부 브라우저에서만 돼요</small>
                  </span>
                </span>
              ) : (
                <a key={p.id} className={p.id} href={`/oauth2/authorization/${p.id}`} onClick={() => rememberNext(next)}>
                  <SsoMark id={p.id} />
                  <span className="sso-label">{SSO_LABEL[p.id] ?? `${p.label}로 계속하기`}</span>
                </a>
              ),
            )}
            {devLogin && (
              <a className="dev" href="/dev/login" onClick={() => rememberNext(next)}>
                개발용 로그인
              </a>
            )}
          </div>
          {session && providers.length === 0 && !devLogin && <p className="small muted center">지금은 로그인할 수 없어요.</p>}
          <p className="tiny faint center">처음 로그인하면 만 14세 이상인지와 약관 동의를 확인해요. 이름과 사진은 받지 않아요.</p>
        </div>
      </div>
    </div>
  )
}
