import { useState } from 'react'
import { Link, Navigate, useLocation, useParams } from 'react-router-dom'
import { Bell, Check } from 'lucide-react'
import { api, ApiError, beacon } from '../api'
import type { Sent, Tile } from '../types'
import { Stamp } from '../components/Artwork'
import { useSession } from '../components/Session'
import { TileArt } from '../components/Tiles'
import { season } from '../season'

export default function Done() {
  const { slug = '' } = useParams()
  const location = useLocation()
  const { session } = useSession()
  const sent: Sent | null = (location.state as Sent | null) ?? readStored(slug)
  const [email, setEmail] = useState('')
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null)
  const [busy, setBusy] = useState(false)
  const [s] = useState(() => season())

  if (!sent) return <Navigate to={`/b/${slug}`} replace />
  // 예전 판에서 저장해 둔 값에는 타일이 없을 수 있다.
  const tile: Tile | undefined = sent.tile ?? undefined
  // 메일이 나가지 않는 설정(log·disabled 모드)이면 신청 칸을 보이지 않는다. 신청해도 알림이 가지 않는다.
  // disabled 면 서버가 notifyToken 도 null 로 주므로 토큰이 없을 때도 숨긴다.
  const mailEnabled = session?.site.mailEnabled === true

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
        <h1>보냈어요</h1>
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

      {tile && (
        <section className="stack" aria-label="보낸 편지">
          {/* 받은 사람의 화면에 놓일 그대로의 타일. 보낸 순간의 그림은 이것 하나다. */}
          <figure className="sent-letter">
            <TileArt tile={tile}>
              <Stamp />
            </TileArt>
            <figcaption>
              <span className="tile-title">{tile.title}</span>
              {tile.artist && <span className="tile-sub">{tile.artist}</span>}
              <span className="tile-from">
                from. <b>{tile.from}</b>
                {tile.nicknamed && <span className="tag">(별명)</span>}
              </span>
            </figcaption>
          </figure>
          <p className="help center" style={{ marginTop: 0 }}>
            {sent.sealed ? '열리는 날 받은 사람에게 이렇게 보여요.' : '받은 사람에게는 이렇게 보여요.'}
          </p>
        </section>
      )}

      {mailEnabled && sent.notifyToken && (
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
          <p className="help">알림은 한 번만 가고 주소는 바로 지워요. 신청은 10분 안에만 할 수 있어요.</p>
        </section>
      )}

      <section className="stack">
        <p className="pitch">
          {s ? `링크 하나 걸어 두면, ${s.key === 'xmas' ? '크리스마스' : '새해 첫날'} 0시에 친구들이 고른 노래가 한꺼번에 열려요.` : '링크 하나 걸어 두면, 친구들이 고른 노래가 내게도 모여요.'}
        </p>
        <Link
          className="btn btn-primary btn-block btn-lg"
          to={s ? `/me/boxes/new?preset=${s.key}` : '/me/boxes/new'}
          onClick={() => beacon({ type: 'SEND_CTA_CLICK', box: slug, kind: 'done' })}
        >
          {s ? s.invite : '나도 뮤직박스 만들기'}
        </Link>
        {sent.showSongs && (
          <Link className="btn btn-ghost btn-block" to={`/b/${slug}/songs`}>
            공개된 노래 보기
          </Link>
        )}
      </section>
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
