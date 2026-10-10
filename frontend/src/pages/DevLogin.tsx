import { useState } from 'react'
import { api, ApiError } from '../api'
import { useSession } from '../components/Session'
import ErrorPage from './ErrorPage'

/** 로컬 개발용 로그인. 서버의 local 프로필에서만 열린다. */
export default function DevLogin() {
  const { session, loading } = useSession()
  const [provider, setProvider] = useState('KAKAO')
  const [userId, setUserId] = useState('dev-user-1')
  const [email, setEmail] = useState('')
  const [verified, setVerified] = useState(false)
  const [error, setError] = useState('')

  if (loading) return null
  if (!session?.site.devLogin) return <ErrorPage status={404} />

  async function login(body: Record<string, unknown>) {
    setError('')
    try {
      const r = await api<{ next: string }>('/api/dev/login', { method: 'POST', body })
      window.location.assign(r.next || '/me')
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '로그인하지 못했어요.')
    }
  }

  return (
    <div className="wrap">
      <div className="login-card stack-lg">
        <div>
          <h1>개발용 로그인</h1>
          <p className="small muted" style={{ marginTop: 6 }}>
            local 프로필에서만 열려요. 처음 쓰는 ID면 가입 확인 화면으로 가요.
          </p>
        </div>
        {error && (
          <div className="notice err" role="alert">
            {error}
          </div>
        )}
        <button type="button" className="btn btn-block" onClick={() => login({ provider: 'KAKAO', userId: 'dev-admin', email: 'admin@musicletter.local', emailVerified: true })}>
          관리자(kakao:dev-admin)로 로그인
        </button>
        <form
          className="stack"
          onSubmit={(e) => {
            e.preventDefault()
            void login({ provider, userId, email, emailVerified: verified })
          }}
        >
          <label className="field">
            <span className="label">제공자</span>
            <select className="select" value={provider} onChange={(e) => setProvider(e.target.value)}>
              <option value="KAKAO">카카오</option>
              <option value="NAVER">네이버</option>
              <option value="GOOGLE">Google</option>
            </select>
          </label>
          <label className="field">
            <span className="label">제공자 사용자 ID</span>
            <input className="input" value={userId} maxLength={64} required onChange={(e) => setUserId(e.target.value)} />
          </label>
          <label className="field">
            <span className="label">
              이메일<span className="opt">선택</span>
            </span>
            <input className="input" type="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="me@example.com" />
          </label>
          <label className="check">
            <input type="checkbox" checked={verified} onChange={(e) => setVerified(e.target.checked)} />
            <span>제공자가 인증한 이메일로 취급(Google처럼)</span>
          </label>
          <button type="submit" className="btn btn-primary btn-block">
            이 사용자로 로그인
          </button>
        </form>
      </div>
    </div>
  )
}
