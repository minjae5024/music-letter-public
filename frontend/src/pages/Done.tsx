import { useState } from 'react'
import { Link, Navigate, useLocation, useParams } from 'react-router-dom'
import { Bell, Check } from 'lucide-react'
import { api, ApiError, beacon } from '../api'
import type { Sent } from '../types'
import { Emblem } from '../components/Artwork'

export default function Done() {
  const { slug = '' } = useParams()
  const location = useLocation()
  const sent: Sent | null = (location.state as Sent | null) ?? readStored(slug)
  const [email, setEmail] = useState('')
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null)
  const [busy, setBusy] = useState(false)

  if (!sent) return <Navigate to={`/b/${slug}`} replace />

  async function subscribe(e: React.FormEvent) {
    e.preventDefault()
    if (!sent || busy) return
    setBusy(true)
    try {
      const r = await api<{ message: string }>(`/api/boxes/${slug}/letters/${sent.letterPublicId}/notify`, {
        method: 'POST',
        body: { token: sent.notifyToken, email },
      })
      setResult({ ok: true, text: r.message })
    } catch (err) {
      setResult({ ok: false, text: err instanceof ApiError ? err.message : '신청하지 못했어요.' })
      setBusy(false)
    }
  }

  return (
    <div className="wrap stack-lg">
      <section className="hero" style={{ paddingTop: 8 }}>
        <div className="emblem" style={{ width: 180 }}>
          <Emblem />
        </div>
        <span className="kicker">Sent with love</span>
        <h1 style={{ marginTop: 8 }}>보냈어요</h1>
        <p className="lead" style={{ marginTop: 10 }}>
          <b>{sent.boxTitle}</b>에 온 <b>{sent.seq}</b>통째 편지예요.
          {sent.sealed && sent.sealUntilText && (
            <>
              <br />
              {sent.sealUntilText}에 다른 편지와 함께 열려요.
            </>
          )}
        </p>
      </section>

      <section className="card stack">
        <p className="label" style={{ marginBottom: 0 }}>
          <span className="row" style={{ gap: 8 }}>
            <Bell size={16} className="accent" />
            주인이 편지를 열면 알림 받기
          </span>
        </p>
        {result ? (
          <p className={`notice ${result.ok ? 'ok' : 'err'}`} role="status">
            {result.ok && <Check size={14} style={{ verticalAlign: -2, marginRight: 6 }} />}
            {result.text}
          </p>
        ) : (
          <form className="search-row" onSubmit={subscribe}>
            <input className="input" type="email" required autoComplete="email" placeholder="이메일" aria-label="알림 받을 이메일" value={email} onChange={(e) => setEmail(e.target.value)} />
            <button className="btn" type="submit" disabled={busy}>
              신청
            </button>
          </form>
        )}
        <p className="help">한 번만 보내고 주소는 바로 지워요. 10분 안에 신청해 주세요.</p>
      </section>

      <div className="stack">
        <Link className="btn btn-primary btn-block btn-lg" to="/me/boxes/new" onClick={() => beacon({ type: 'SEND_CTA_CLICK', box: slug, kind: 'done' })}>
          나도 뮤직박스 만들기
        </Link>
        <Link className="btn btn-ghost btn-block" to={`/b/${slug}/songs`}>
          공개된 노래 보기
        </Link>
      </div>
    </div>
  )
}

function readStored(slug: string): Sent | null {
  try {
    const raw = sessionStorage.getItem(`ml-sent-${slug}`)
    return raw ? (JSON.parse(raw) as Sent) : null
  } catch {
    return null
  }
}
