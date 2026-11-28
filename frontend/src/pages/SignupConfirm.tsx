import { useEffect, useId, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { ChevronDown, ChevronRight } from 'lucide-react'
import { api, ApiError } from '../api'
import { currentUtm } from '../attribution'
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

type ItemProps = {
  checked: boolean
  onChange: (v: boolean) => void
  required?: boolean
  label: React.ReactNode
  sub?: React.ReactNode
  /** 오른쪽 "보기"(새 창의 약관)나 펼쳐 보는 고지 표. */
  link?: string
  detail?: [string, string][]
}

/** 동의 항목 한 줄: [필수]/[선택] 표시, 체크, 오른쪽에 보기 링크나 내용 펼치기. 펼치기는 체크와 따로 누른다. */
function AgreeItem({ checked, onChange, required, label, sub, link, detail }: ItemProps) {
  const [open, setOpen] = useState(false)
  const detailId = useId()
  return (
    <li className="agree-item">
      <div className="agree-row">
        <label className="check">
          <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} required={required} />
          <span>
            <span className={`agree-tag${required ? ' is-required' : ''}`}>{required ? '필수' : '선택'}</span>
            {label}
            {sub && <span className="sub">{sub}</span>}
          </span>
        </label>
        {link && (
          <Link className="agree-more" to={link} target="_blank">
            보기
            <ChevronRight size={15} aria-hidden="true" />
          </Link>
        )}
        {detail && (
          <button type="button" className="agree-more" aria-expanded={open} aria-controls={detailId} onClick={() => setOpen((o) => !o)}>
            내용
            <ChevronDown size={15} aria-hidden="true" className={open ? 'is-open' : undefined} />
          </button>
        )}
      </div>
      {detail && (
        <div id={detailId} className="agree-detail" hidden={!open}>
          <ConsentTable rows={detail} />
        </div>
      )}
    </li>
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

  // 선택 항목은 로그인 계정의 이메일이 있을 때만 있다(메일을 끈 동안에는 서버가 주지 않는다).
  const hasOptional = !!pending.loginEmail
  const requiredDone = age && terms && privacy
  const allChecked = requiredDone && (!hasOptional || useLoginEmail)

  function setAll(v: boolean) {
    setAge(v)
    setTerms(v)
    setPrivacy(v)
    if (hasOptional) setUseLoginEmail(v)
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    if (!requiredDone) return
    setBusy(true)
    setError('')
    try {
      const r = await api<{ next: string }>('/api/signup/confirm', {
        method: 'POST',
        body: { ageOver14: age, agreeTerms: terms, agreePrivacy: privacy, useLoginEmail: useLoginEmail && hasOptional, ...currentUtm() },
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
          <h1>가입</h1>
          <p className="muted small" style={{ marginTop: 6 }}>
            {pending.providerLabel} 계정으로 처음 오셨어요. 약관에 동의하면 바로 가입돼요.
          </p>
        </div>
        {error && (
          <div className="notice err" role="alert">
            {error}
          </div>
        )}
        <div className="agree">
          <label className="check agree-all">
            <input type="checkbox" checked={allChecked} onChange={(e) => setAll(e.target.checked)} />
            <span>
              전체 동의
              {hasOptional && <span className="sub">선택 항목(이메일 알림)이 포함돼요. 선택 항목은 동의하지 않아도 가입할 수 있어요.</span>}
            </span>
          </label>
          <ul className="agree-list">
            <AgreeItem required checked={age} onChange={setAge} label="만 14세 이상입니다" />
            <AgreeItem required checked={terms} onChange={setTerms} label="이용약관 동의" link="/p/terms" />
            <AgreeItem
              required
              checked={privacy}
              onChange={setPrivacy}
              label="개인정보 수집·이용 동의"
              detail={[
                ['목적', '회원 구분과 로그인, 뮤직박스·수신함 제공'],
                ['항목', '로그인 제공자, 제공자 회원번호, 만 14세 이상 확인 시각, 동의 기록'],
                ['보유 기간', '탈퇴할 때까지(탈퇴하면 바로 지워요)'],
                ['동의하지 않으면', '동의하지 않을 수 있지만, 그러면 가입할 수 없어요.'],
              ]}
            />
            {hasOptional && (
              <AgreeItem
                checked={useLoginEmail}
                onChange={setUseLoginEmail}
                label="이메일로 새 편지 알림 받기"
                sub={
                  <>
                    {pending.loginEmail}
                    {!pending.loginEmailVerified && ' · 가입한 뒤 알림 설정에서 인증 메일을 확인하면 알림이 와요.'}
                  </>
                }
                detail={[
                  ['목적', '새 편지와 박스가 열린 것을 메일로 알려 드리기'],
                  ['항목', '이메일 주소'],
                  ['보유 기간', '알림 설정에서 지우거나 탈퇴할 때까지'],
                  ['동의하지 않으면', '동의하지 않아도 가입할 수 있어요. 알림은 나중에 알림 설정에서 켤 수 있어요.'],
                ]}
              />
            )}
          </ul>
          <p className="tiny faint agree-foot">
            자세한 내용은 <Link to="/p/privacy" target="_blank">개인정보처리방침</Link>에서 볼 수 있어요.
          </p>
        </div>
        <div className="stack">
          <button type="submit" className="btn btn-primary btn-block btn-lg" disabled={busy || !requiredDone} aria-describedby="agree-hint">
            {busy ? '가입하는 중…' : '동의하고 가입하기'}
          </button>
          <p id="agree-hint" className="tiny faint center" hidden={requiredDone}>
            필수 항목에 모두 동의하면 가입할 수 있어요.
          </p>
          <Link className="btn btn-ghost btn-block" to="/">
            취소
          </Link>
        </div>
      </form>
    </div>
  )
}
