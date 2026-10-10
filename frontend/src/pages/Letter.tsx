import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ExternalLink, Flag, Share2 } from 'lucide-react'
import { api, ApiError, COPY_FAILED, shareOrCopy } from '../api'
import type { PublicLetter } from '../types'
import { Back, Spinner } from '../components/Ui'
import { TileArt } from '../components/Tiles'
import { Player } from '../components/LetterModal'
import ReportModal from '../components/ReportModal'
import { Stamp } from '../components/Artwork'
import { useToast } from '../components/Toast'
import ErrorPage from './ErrorPage'

export default function Letter() {
  const { slug = '', publicId = '' } = useParams()
  const { toast } = useToast()
  const [data, setData] = useState<PublicLetter | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [reporting, setReporting] = useState(false)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    api<PublicLetter>(`/api/boxes/${slug}/letters/${publicId}`)
      .then(setData)
      .catch((e) => setError(e instanceof ApiError ? e : new ApiError(500, 'ERROR', '')))
  }, [slug, publicId])

  if (error) return <ErrorPage status={error.status} message={error.message} />
  if (!data) return <div className="wrap"><Spinner /></div>
  const { tile, box } = data

  async function report(v: { reason: string; detail: string; email: string }) {
    setBusy(true)
    try {
      const r = await api<{ notice: string }>('/api/report', { method: 'POST', body: { letterRef: publicId, ...v } })
      toast(r.notice)
      setReporting(false)
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '신고하지 못했어요.', 'err')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="wrap stack-lg">
      <Back to={`/b/${slug}/songs`}>{box.title}</Back>

      <article className="card stack" style={{ position: 'relative' }}>
        <Stamp />
        <span className="kicker">A little letter for you</span>
        <div className="row" style={{ gap: 16, alignItems: 'flex-start' }}>
          <div style={{ width: 96, flex: 'none' }}>
            <TileArt tile={tile} />
          </div>
          <div className="grow">
            <h1 style={{ fontSize: 24 }}>{tile.title}</h1>
            {tile.artist && <p className="muted">{tile.artist}</p>}
            <p className="from" style={{ marginTop: 8 }}>
              from. <b>{tile.meta}</b>
            </p>
          </div>
        </div>
        {tile.play && <Player videoId={tile.play} thumb={tile.thumb} title={tile.title} />}
        {tile.note && <p className="small muted">{tile.note}</p>}
        <blockquote className="quote">{tile.message ?? '메시지 없이 노래만 보냈어요.'}</blockquote>
      </article>

      <div className="stack">
        <Link className="btn btn-primary btn-block btn-lg" to={`/b/${slug}`}>
          이 박스에 노래 보내기
        </Link>
        <div className="row-wrap">
          <button
            type="button"
            className="btn btn-sm"
            onClick={async () => {
              const r = await shareOrCopy(data.shareUrl, `${box.title}에 온 노래`)
              if (r === 'copied') toast('링크를 복사했어요')
              if (r === 'failed') toast(COPY_FAILED, 'err')
            }}
          >
            <Share2 size={14} />
            공유
          </button>
          <a className="btn btn-sm btn-ghost" href={tile.yt} target="_blank" rel="noopener">
            <ExternalLink size={14} />
            {tile.ytLabel}
          </a>
          <button type="button" className="btn btn-sm btn-ghost" style={{ marginLeft: 'auto' }} onClick={() => setReporting(true)}>
            <Flag size={14} />
            신고
          </button>
        </div>
      </div>

      <ReportModal open={reporting} onClose={() => setReporting(false)} reasons={data.reasons} mode="public" busy={busy} onSubmit={report} />
    </div>
  )
}
