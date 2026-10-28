import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { api, ApiError } from '../api'
import type { Reason } from '../types'
import { useSession } from '../components/Session'
import { Spinner } from '../components/Ui'
import { loginHref } from '../loginNext'

/** 공개된 편지를 주소로 신고하는 양식. 로그인한 회원만 쓴다(비회원은 문의 메일로). */
export default function Report() {
  const [params] = useSearchParams()
  const { session, loading } = useSession()
  const [reasons, setReasons] = useState<Reason[]>([])
  const [letterRef, setLetterRef] = useState(params.get('letter') ?? '')
  const [reason, setReason] = useState('HARASSMENT')
  const [detail, setDetail] = useState('')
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
      const r = await api<{ notice: string }>('/api/report', { method: 'POST', body: { letterRef, reason, detail } })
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

  if (loading) return <div className="wrap"><Spinner /></div>
  const contact = session?.site.contactEmail
  // 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 결과 메일을 약속하지 않는다. 제출 뒤 문구는 서버가 준다.
  const mailOff = session?.site.mailMode === 'disabled'

  return (
    <div className="wrap stack-lg">
      <section>
        <h1 style={{ marginTop: 6 }}>신고하기</h1>
        <p className="muted" style={{ marginTop: 6 }}>
          공개된 편지를 신고하는 곳이에요. {mailOff ? '24시간 안에 확인해요.' : '24시간 안에 확인하고, 알림용 이메일을 인증해 두셨다면 결과를 그 주소로 알려 드려요.'}{' '}
          개인정보·성적인 내용이거나 여러 명이 신고한 편지는 확인할 때까지 공개 목록에서 내려요.
        </p>
      </section>
      {!session?.me ? (
        <div className="stack">
          <p>신고는 로그인한 회원만 할 수 있어요. 로그인하면 이 화면으로 돌아와요.</p>
          <div>
            <Link className="btn btn-primary" to={loginHref(`/report${letterRef ? `?letter=${encodeURIComponent(letterRef)}` : ''}`)}>
              로그인하고 신고하기
            </Link>
          </div>
          <p className="small muted">
            회원이 아니면 문의 메일{contact ? <> (<a href={`mailto:${contact}`}>{contact}</a>)</> : null}로 편지 주소와 사유를 보내 신고할 수 있어요.
          </p>
        </div>
      ) : (
        <>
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
            <button className="btn btn-danger btn-block" type="submit" disabled={busy}>
              신고
            </button>
          </form>
        </>
      )}
      <p className="small muted">
        저작권·초상권 같은 권리 침해는 <Link to="/p/report">신고 안내</Link>를 봐 주세요.
      </p>
    </div>
  )
}
