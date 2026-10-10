import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api, ApiError } from '../api'
import type { SignupPending } from '../types'

/** 동의를 받을 때 알리는 네 가지(목적, 항목, 보유 기간, 동의하지 않을 때). */
function ConsentTable({ rows }: { rows: [string, string][] }) {
  return (
    <div className="table-wrap consent">
      <table className="data">
        <tbody>
          {rows.map(([k, v]) => (
            <tr key={k}>
              <th scope="row">{k}</th>
              <td>{v}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

export default function SignupConfirm() {
  const navigate = useNavigate()
  const [pending, setPending] = useState<SignupPending | null>(null)
  const [age, setAge] = useState(false)
  const [terms, setTerms] = useState(false)
  const [privacy, setPrivacy] = useState(false)
  const [useLoginEmail, setUseLoginEmail] = useState(false)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    api<SignupPending>('/api/signup/pending')
      .then(setPending)
      .catch(() => navigate('/login', { replace: true }))
  }, [navigate])

  if (!pending) return null

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      const r = await api<{ next: string }>('/api/signup/confirm', {
        method: 'POST',
        body: { ageOver14: age, agreeTerms: terms, agreePrivacy: privacy, useLoginEmail: useLoginEmail && !!pending?.loginEmail },
      })
      window.location.assign(r.next || '/me')
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '가입하지 못했어요.')
      setBusy(false)
    }
  }

  return (
    <div className="wrap">
      <form className="login-card stack-lg" onSubmit={submit}>
        <div>
          <span className="kicker">Welcome</span>
          <h1 style={{ marginTop: 6 }}>가입</h1>
          <p className="muted small" style={{ marginTop: 6 }}>
            {pending.providerLabel} 계정으로 처음 오셨어요. 아래에 동의하면 가입이 끝나요.
          </p>
        </div>
        {error && (
          <div className="notice err" role="alert">
            {error}
          </div>
        )}
        <div className="card soft stack">
          <label className="check">
            <input type="checkbox" checked={age} onChange={(e) => setAge(e.target.checked)} required />
            <span>
              만 14세 이상입니다<span className="req">필수</span>
            </span>
          </label>
          <label className="check">
            <input type="checkbox" checked={terms} onChange={(e) => setTerms(e.target.checked)} required />
            <span>
              이용약관에 동의합니다<span className="req">필수</span>{' '}
              <Link className="small" to="/p/terms" target="_blank">
                보기
              </Link>
            </span>
          </label>
          <label className="check">
            <input type="checkbox" checked={privacy} onChange={(e) => setPrivacy(e.target.checked)} required />
            <span>
              개인정보 수집·이용에 동의합니다<span className="req">필수</span>{' '}
              <Link className="small" to="/p/privacy" target="_blank">
                보기
              </Link>
            </span>
          </label>
          <ConsentTable
            rows={[
              ['목적', '회원 구분과 로그인, 뮤직박스·수신함 제공'],
              ['항목', '로그인 제공자, 제공자 회원번호, 만 14세 이상 확인 시각, 동의 기록'],
              ['보유 기간', '탈퇴할 때까지(탈퇴하면 바로 지워요)'],
              ['동의하지 않으면', '동의하지 않을 수 있지만, 그러면 가입할 수 없어요.'],
            ]}
          />
        </div>
        {pending.loginEmail && (
          <div className="card soft stack">
            <label className="check">
              <input type="checkbox" checked={useLoginEmail} onChange={(e) => setUseLoginEmail(e.target.checked)} />
              <span>
                로그인 계정의 이메일({pending.loginEmail})로 새 편지 알림 받기<span className="req">선택</span>
                {!pending.loginEmailVerified && <span className="sub">가입한 뒤 알림 설정에서 인증 메일을 받아 확인하면 알림이 와요.</span>}
              </span>
            </label>
            <ConsentTable
              rows={[
                ['목적', '새 편지와 봉인이 열린 것을 메일로 알려 드리기'],
                ['항목', '이메일 주소'],
                ['보유 기간', '알림 설정에서 지우거나 탈퇴할 때까지'],
                ['동의하지 않으면', '동의하지 않아도 가입할 수 있어요. 알림은 나중에 알림 설정에서 켤 수 있어요.'],
              ]}
            />
          </div>
        )}
        <div className="stack">
          <button type="submit" className="btn btn-primary btn-block btn-lg" disabled={busy}>
            가입하기
          </button>
          <Link className="btn btn-ghost btn-block" to="/">
            취소
          </Link>
        </div>
      </form>
    </div>
  )
}
