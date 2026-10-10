import { useEffect, useMemo, useState } from 'react'
import { Navigate, useSearchParams } from 'react-router-dom'
import { api, COPY_FAILED, copyText } from '../api'
import { Emblem } from '../components/Artwork'
import { useSession } from '../components/Session'
import { useToast } from '../components/Toast'
import { detectInApp, escapedOnce, externalUrl, opensExternallyByItself } from '../inapp'
import { rememberNext, safeNext } from '../loginNext'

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
                  {p.label}로 계속하기
                  <small>외부 브라우저에서만 돼요</small>
                </span>
              ) : (
                <a key={p.id} className={p.id} href={`/oauth2/authorization/${p.id}`} onClick={() => rememberNext(next)}>
                  {p.label}로 계속하기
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
