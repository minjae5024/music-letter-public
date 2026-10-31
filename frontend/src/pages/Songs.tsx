import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { Flag, LockKeyhole, Send, Share2 } from 'lucide-react'
import { api, ApiError, beacon, COPY_FAILED, shareOrCopy } from '../api'
import type { SongsPage, Tile } from '../types'
import { Empty, Pager, Profile, Spinner, StickyCta } from '../components/Ui'
import { TileGrid } from '../components/Tiles'
import LetterModal from '../components/LetterModal'
import ReportModal from '../components/ReportModal'
import { useToast } from '../components/Toast'
import { useSession } from '../components/Session'
import { letterPath, loginHref } from '../loginNext'
import ErrorPage from './ErrorPage'
import { YoutubeIcon } from '../components/YoutubeIcon'

export default function Songs() {
  const { slug = '' } = useParams()
  const [params, setParams] = useSearchParams()
  const page = Number(params.get('page') || 0)
  const navigate = useNavigate()
  const { toast } = useToast()
  const { session } = useSession()
  const [data, setData] = useState<SongsPage | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [open, setOpen] = useState<Tile | null>(null)
  const [reporting, setReporting] = useState<Tile | null>(null)
  const [busy, setBusy] = useState(false)
  const [reload, setReload] = useState(0)

  useEffect(() => {
    if (reload === 0) setData(null)
    api<SongsPage>(`/api/boxes/${slug}/songs?page=${page}`)
      .then(setData)
      .catch((e) => setError(e instanceof ApiError ? e : new ApiError(500, 'ERROR', '')))
  }, [slug, page, reload])

  if (error) return <ErrorPage status={error.status} message={error.message} />
  if (!data) return <div className="wrap"><Spinner /></div>
  const { box } = data

  async function share() {
    const r = await shareOrCopy(box.shareUrl, box.title)
    if (r === 'copied') toast('링크를 복사했어요')
    if (r === 'failed') toast(COPY_FAILED, 'err')
  }

  function openReport(tile: Tile) {
    // 공개 신고는 로그인한 회원만 한다. 로그인하면 그 편지 화면으로 돌아와 신고 창을 연다.
    if (!session?.me) navigate(loginHref(letterPath(slug, tile.publicId, true)))
    else setReporting(tile)
  }

  async function report(v: { reason: string; detail: string }) {
    if (!reporting) return
    setBusy(true)
    try {
      const r = await api<{ notice: string }>('/api/report', { method: 'POST', body: { letterRef: reporting.publicId, reason: v.reason, detail: v.detail } })
      toast(r.notice)
      setReporting(null)
      setOpen(null)
      // 공개가 자동으로 멈췄으면 목록에서 빠진다.
      setReload((n) => n + 1)
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '신고하지 못했어요.', 'err')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="wrap stack-lg">
      <Profile
        kicker="누군가의 취향이, 나에게 닿는 곳"
        title={box.title}
        description={box.description}
        stats={[
          { label: '도착한 편지', value: box.letterCount },
          { label: '함께 듣는 노래', value: box.publishedCount },
        ]}
        sealed={box.sealed}
        actions={
          <>
            <Link id="send-cta" className="btn btn-primary btn-lg" to={`/b/${slug}`}>
              <Send size={16} />
              노래 보내기
            </Link>
            <button type="button" className="btn btn-outline btn-lg" onClick={share}>
              <Share2 size={16} />
              공유하기
            </button>
          </>
        }
        foot="이름은 몰라도, 마음은 들을 수 있으니까."
      />

      {box.owner && (
        <div className="notice">
          내 뮤직박스예요. <Link to={`/me/boxes/${box.ownerBoxId}`}>수신함 열기</Link>
        </div>
      )}
      {box.sealed && (
        <div className="sealed-box">
          <LockKeyhole size={26} />
          <div>
            <p className="small muted">열리기 전</p>
            <p className="when">{box.sealUntilText}에 열려요</p>
            {box.remaining && <p className="small muted">{box.remaining}</p>}
          </div>
        </div>
      )}

      {!box.sealed && (
        <section className="stack">
          <div className="row between">
            <h2>함께 듣는 노래</h2>
            <span className="small muted">{box.publishedCount}곡</span>
          </div>
          {data.tiles.length === 0 ? (
            <Empty title="아직 공개된 노래가 없어요" text="첫 노래를 보내 보세요." />
          ) : (
            <TileGrid tiles={data.tiles} onOpen={setOpen} />
          )}
          <Pager page={data.page} totalPages={data.totalPages} onPage={(p) => setParams(p > 0 ? { page: String(p) } : {})} />
        </section>
      )}

      <div className="center">
        <Link className="btn btn-sm btn-ghost" to="/me/boxes/new" onClick={() => beacon({ type: 'SEND_CTA_CLICK', box: slug, kind: 'public' })}>
          나도 뮤직박스 만들기
        </Link>
      </div>

      <LetterModal
        tile={open}
        onClose={() => setOpen(null)}
        actions={
          open && (
            <>
              {/* 모달이 넣은 방문 기록을 편지 화면으로 바꿔, 편지 화면에서 뒤로 가면 목록으로 온다. */}
              <button type="button" className="btn btn-sm" onClick={() => navigate(open.pageUrl ?? `/b/${slug}/l/${open.publicId}`, { replace: true })}>
                편지 보기
              </button>
              {open.yt && (
                <a className="btn btn-sm btn-ghost" href={open.yt} target="_blank" rel="noopener">
                  <YoutubeIcon height={14} />
                  {open.ytLabel}
                </a>
              )}
              <button type="button" className="btn btn-sm btn-ghost" style={{ marginLeft: 'auto' }} onClick={() => openReport(open)}>
                <Flag size={14} />
                신고
              </button>
            </>
          )
        }
      />
      <ReportModal open={reporting !== null} onClose={() => setReporting(null)} reasons={data.reasons} mode="public" busy={busy} onSubmit={report} />
      <StickyCta targetId="send-cta" to={`/b/${slug}`}>
        노래 보내기
      </StickyCta>
    </div>
  )
}
