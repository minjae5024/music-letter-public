import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { Flag } from 'lucide-react'
import { api, ApiError } from '../api'
import type { Reason } from '../types'

/** 공개된 편지를 주소로 신고하는 양식. */
export default function Report() {
  const [params] = useSearchParams()
  const [reasons, setReasons] = useState<Reason[]>([])
  const [letterRef, setLetterRef] = useState(params.get('letter') ?? '')
  const [reason, setReason] = useState('HARASSMENT')
  const [detail, setDetail] = useState('')
  const [email, setEmail] = useState('')
  const [error, setError] = useState('')
  const [done, setDone] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    api<{ reasons: Reason[] }>('/api/report/reasons').then((r) => setReasons(r.reasons)).catch(() => {})
  }, [])

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      const r = await api<{ notice: string }>('/api/report', { method: 'POST', body: { letterRef, reason, detail, email } })
      setDone(r.notice)
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '신고하지 못했어요.')
    } finally {
      setBusy(false)
    }
  }

  if (done) {
    return (
      <div className="wrap stack">
        <h1>신고를 접수했어요</h1>
        <p className="muted">{done}</p>
        <div>
          <Link className="btn" to="/">
            처음으로
          </Link>
        </div>
      </div>
    )
  }

  return (
    <div className="wrap stack-lg">
      <section>
        <span className="kicker">
          <Flag size={12} /> Report
        </span>
        <h1 style={{ marginTop: 6 }}>신고하기</h1>
        <p className="muted" style={{ marginTop: 6 }}>
          공개된 편지를 신고하는 곳이에요. 24시간 안에 확인하고 결과를 이메일로 알려 드려요.
        </p>
      </section>
      {error && (
        <div className="notice err" role="alert">
          {error}
        </div>
      )}
      <form className="composer" onSubmit={submit}>
        <label className="field">
          <span className="label">편지 주소</span>
          <input className="input" required value={letterRef} onChange={(e) => setLetterRef(e.target.value)} placeholder="https://…/b/…/l/…" />
        </label>
        <label className="field">
          <span className="label">사유</span>
          <select className="select" value={reason} onChange={(e) => setReason(e.target.value)}>
            {reasons.map((r) => (
              <option key={r.name} value={r.name}>
                {r.label}
              </option>
            ))}
          </select>
        </label>
        <label className="field">
          <span className="label">
            내용<span className="opt">선택</span>
          </span>
          <textarea className="textarea" maxLength={500} value={detail} onChange={(e) => setDetail(e.target.value)} />
        </label>
        <label className="field">
          <span className="label">결과를 받을 이메일</span>
          <input className="input" type="email" required autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} />
          <span className="help">결과를 알릴 때만 쓰고 1년 뒤 지워요.</span>
        </label>
        <button className="btn btn-danger btn-block" type="submit" disabled={busy}>
          신고
        </button>
      </form>
      <p className="small muted">
        저작권·초상권 같은 권리 침해는 <Link to="/p/report">신고 안내</Link>를 봐 주세요.
      </p>
    </div>
  )
}
