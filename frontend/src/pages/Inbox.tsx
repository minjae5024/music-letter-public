import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { Copy, Eye, EyeOff, Flag, Image, LockKeyhole, Settings2, Share2, Trash2 } from 'lucide-react'
import { api, ApiError, beacon, COPY_FAILED, copyText, shareOrCopy } from '../api'
import type { Inbox as InboxData, Notice, Tile } from '../types'
import { Back, Empty, Pager, Spinner } from '../components/Ui'
import { TileGrid } from '../components/Tiles'
import LetterModal from '../components/LetterModal'
import ReportModal from '../components/ReportModal'
import CardSaveModal from '../components/CardSaveModal'
import { useToast } from '../components/Toast'
import ErrorPage from './ErrorPage'
import { YoutubeIcon } from '../components/YoutubeIcon'

type Tab = 'all' | 'published' | 'hidden'

export default function Inbox() {
  const { id = '' } = useParams()
  const [params, setParams] = useSearchParams()
  const tab = (params.get('tab') as Tab) || 'all'
  const page = Number(params.get('page') || 0)
  const navigate = useNavigate()
  const { toast } = useToast()
  const [data, setData] = useState<InboxData | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [open, setOpen] = useState<Tile | null>(null)
  const [cardFor, setCardFor] = useState<Tile | null>(null)
  const [boxCardOpen, setBoxCardOpen] = useState(false)
  const [boxCardGuide, setBoxCardGuide] = useState(false)
  const [reportFor, setReportFor] = useState<Tile | null>(null)
  const [busy, setBusy] = useState(false)
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [sealInput, setSealInput] = useState('')

  const load = useCallback(() => {
    return api<InboxData>(`/api/me/boxes/${id}?tab=${tab}&page=${page}`)
      .then((d) => {
        setData(d)
        setTitle(d.box.title)
        setDescription(d.box.description ?? '')
        setSealInput(d.box.sealInput ?? '')
      })
      .catch((e) => setError(e instanceof ApiError ? e : new ApiError(500, 'ERROR', '')))
  }, [id, tab, page])

  useEffect(() => {
    void load()
  }, [load])

  useEffect(() => {
    if (params.get('created')) {
      // 막 만든 박스: 스토리 카드와 올리는 순서를 바로 보여 준다.
      setBoxCardGuide(true)
      setBoxCardOpen(true)
      params.delete('created')
      setParams(params, { replace: true })
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  if (error) return <ErrorPage status={error.status} message={error.message} />
  if (!data) return <div className="wrap"><Spinner /></div>
  const { box } = data

  async function act(path: string, body?: unknown, closeAfter = true) {
    setBusy(true)
    try {
      const r = await api<Notice | undefined>(path, { method: 'POST', body })
      if (r?.notice) toast(r.notice)
      if (closeAfter) {
        setOpen(null)
        setReportFor(null)
      }
      await load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '처리하지 못했어요.', 'err')
    } finally {
      setBusy(false)
    }
  }

  function openTile(tile: Tile) {
    setOpen(tile)
    if (tile.unread && tile.id) {
      api(`/api/me/letters/${tile.id}/read`, { method: 'POST' })
        .then(() =>
          setData((d) =>
            d
              ? { ...d, counts: { ...d.counts, unread: Math.max(0, d.counts.unread - 1) }, tiles: d.tiles.map((t) => (t.id === tile.id ? { ...t, unread: false } : t)) }
              : d,
          ),
        )
        .catch(() => {})
    }
  }

  async function copy() {
    try {
      await copyText(data!.shareUrl)
      beacon({ type: 'BOX_SHARED', box: data!.box.slug, kind: 'copy' })
      toast('링크를 복사했어요')
    } catch {
      toast('복사하지 못했어요. 길게 눌러 복사해 주세요.', 'err')
    }
  }

  return (
    <div className="wrap stack-lg">
      <Back to="/me">내 뮤직박스</Back>
      {data.notifyIssue && (
        <div className="notice warn">
          카카오 알림 연결이 끊겼어요. <Link to="/me/settings/notifications">알림 설정</Link>에서 다시 연결해 주세요.
        </div>
      )}
      {box.suspended && <div className="notice warn">운영 정책에 따라 이 박스의 공개 페이지와 보내기를 닫았어요. 받은 편지는 그대로 볼 수 있어요.</div>}
      {box.paused && <div className="notice">편지 받기를 잠시 멈췄어요. 보내는 사람에게는 멈췄다는 안내가 보여요.</div>}

      <section className="stack">
        <div>
          <h1>{box.title}</h1>
          {box.description && <p className="muted">{box.description}</p>}
          <div className="row-wrap small muted" style={{ marginTop: 8 }}>
            <span>
              도착한 마음 <b style={{ color: 'var(--text)' }}>{box.letterCount}</b>
            </span>
            {!data.sealed && (
              <span>
                함께 듣는 노래 <b style={{ color: 'var(--text)' }}>{box.publishedCount}</b>
              </span>
            )}
          </div>
        </div>
        <div className="share">
          <code>{data.shareUrl}</code>
          <button type="button" className="btn btn-sm btn-primary" onClick={copy}>
            <Copy size={14} />
            링크 복사
          </button>
          <button
            type="button"
            className="btn btn-sm"
            onClick={async () => {
              const r = await shareOrCopy(data.shareUrl, box.title)
              if (r === 'shared' || r === 'copied') beacon({ type: 'BOX_SHARED', box: box.slug, kind: r === 'shared' ? 'share' : 'copy' })
              if (r === 'copied') toast('링크를 복사했어요')
              if (r === 'failed') toast(COPY_FAILED, 'err')
            }}
            aria-label="공유"
          >
            <Share2 size={14} />
          </button>
        </div>
        <div className="row-wrap">
          <Link className="btn btn-sm btn-ghost" to={`/b/${box.slug}/songs`} target="_blank">
            <Eye size={14} />
            공개된 노래
          </Link>
          <button type="button" className="btn btn-sm btn-ghost" onClick={() => setBoxCardOpen(true)}>
            <Image size={14} />
            박스 카드 저장
          </button>
        </div>
      </section>

      {data.sealed ? (
        <section className="stack">
          <div className="sealed-box">
            <LockKeyhole size={26} />
            <div className="grow">
              <p className="small muted">열리기 전</p>
              <p className="when">{box.sealUntilText}에 열려요</p>
              <p className="small muted">
                {box.remaining} · 도착한 편지 {data.counts.all}통{data.lastArrival && ` · 마지막 도착 ${data.lastArrival}`}
              </p>
            </div>
          </div>
          <details className="card">
            <summary style={{ fontWeight: 600, cursor: 'pointer' }}>여는 날 바꾸기</summary>
            <div className="stack" style={{ marginTop: 14 }}>
              <form
                className="stack"
                onSubmit={(e) => {
                  e.preventDefault()
                  void act(`/api/me/boxes/${id}/seal`, { sealUntil: sealInput }, false)
                }}
              >
                <label className="field">
                  <span className="label">새 날짜</span>
                  <input className="input" type="datetime-local" value={sealInput} onChange={(e) => setSealInput(e.target.value)} required />
                </label>
                <button className="btn btn-sm" type="submit" disabled={busy}>
                  날짜 바꾸기
                </button>
              </form>
              <button
                type="button"
                className="btn btn-sm btn-primary"
                disabled={busy}
                onClick={() => {
                  if (window.confirm('지금 열까요? 열고 나면 다시 닫을 수 없어요.')) void act(`/api/me/boxes/${id}/open`, undefined, false)
                }}
              >
                지금 열기
              </button>
            </div>
          </details>
        </section>
      ) : (
        <section className="stack">
          <nav className="tabs" aria-label="편지 보기">
            {(
              [
                ['all', '전체', data.counts.all],
                ['published', '공개', data.counts.published],
                ['hidden', '숨김', data.counts.hidden],
              ] as [Tab, string, number][]
            ).map(([key, label, n]) => (
              <button key={key} type="button" className={tab === key ? 'on' : ''} onClick={() => setParams(key === 'all' ? {} : { tab: key })}>
                {label}
                <span className="count">{n}</span>
              </button>
            ))}
          </nav>
          {data.justOpened && data.tiles.length > 0 && (
            <div className="notice">박스가 열렸어요. 마음에 드는 편지를 눌러 카드로 저장하면 스토리에 올릴 수 있어요.</div>
          )}
          {data.tiles.length === 0 ? (
            <Empty title={tab === 'all' ? '아직 편지가 없어요' : tab === 'published' ? '공개한 편지가 없어요' : '숨긴 편지가 없어요'} text={tab === 'all' ? '링크를 프로필에 걸어 보세요.' : undefined}>
              {tab === 'all' && (
                <button type="button" className="btn btn-primary" onClick={copy}>
                  내 링크 복사하기
                </button>
              )}
            </Empty>
          ) : (
            <TileGrid tiles={data.tiles} owner onOpen={openTile} />
          )}
          <Pager page={data.page} totalPages={data.totalPages} onPage={(p) => setParams({ ...(tab !== 'all' ? { tab } : {}), ...(p > 0 ? { page: String(p) } : {}) })} />
        </section>
      )}

      <details className="card">
        <summary style={{ fontWeight: 600, cursor: 'pointer' }}>
          <Settings2 size={14} style={{ verticalAlign: -2, marginRight: 6 }} />
          박스 설정
        </summary>
        <div className="stack" style={{ marginTop: 14 }}>
          <form
            className="stack"
            onSubmit={(e) => {
              e.preventDefault()
              void act(`/api/me/boxes/${id}/settings`, { title, description }, false)
            }}
          >
            <label className="field">
              <span className="label">제목</span>
              <input className="input" value={title} maxLength={30} required onChange={(e) => setTitle(e.target.value)} />
            </label>
            <label className="field">
              <span className="label">
                소개<span className="opt">선택</span>
              </span>
              <input className="input" value={description} maxLength={80} onChange={(e) => setDescription(e.target.value)} />
            </label>
            <button className="btn btn-sm" type="submit" disabled={busy}>
              저장
            </button>
          </form>
          <hr className="divider" />
          <div className="row-wrap">
            <button type="button" className="btn btn-sm" disabled={busy} onClick={() => act(`/api/me/boxes/${id}/pause`, { paused: !box.paused }, false)}>
              {box.paused ? '편지 다시 받기' : '편지 받기 잠시 멈추기'}
            </button>
            <button
              type="button"
              className="btn btn-sm"
              disabled={busy}
              onClick={() => {
                if (window.confirm('오늘 들어온 편지를 모두 숨길까요? 숨김 탭에서 다시 꺼낼 수 있어요.')) void act(`/api/me/boxes/${id}/hide-today`, undefined, false)
              }}
            >
              오늘 들어온 편지 모두 숨기기
            </button>
          </div>
          <hr className="divider" />
          <button
            type="button"
            className="btn btn-sm btn-danger"
            disabled={busy}
            onClick={async () => {
              if (!window.confirm('뮤직박스를 지울까요? 받은 편지도 모두 지워지고 되돌릴 수 없어요.')) return
              try {
                const r = await api<Notice>(`/api/me/boxes/${id}/delete`, { method: 'POST' })
                toast(r.notice)
                navigate('/me')
              } catch (e) {
                toast(e instanceof ApiError ? e.message : '지우지 못했어요.', 'err')
              }
            }}
          >
            <Trash2 size={14} />
            뮤직박스 지우기
          </button>
        </div>
      </details>

      <LetterModal
        tile={open}
        onClose={() => setOpen(null)}
        actions={
          open && (
            <>
              {open.yt && (
                <a className="btn btn-sm" href={open.yt} target="_blank" rel="noopener">
                  <YoutubeIcon height={14} />
                  {open.ytLabel}
                </a>
              )}
              {open.status === 'RECEIVED' && (
                <button type="button" className="btn btn-sm btn-ghost" disabled={busy} onClick={() => act(`/api/me/letters/${open.id}/publish`)}>
                  <Eye size={14} />
                  공개
                </button>
              )}
              {open.status === 'PUBLISHED' && (
                <button type="button" className="btn btn-sm btn-ghost" disabled={busy} onClick={() => act(`/api/me/letters/${open.id}/unpublish`)}>
                  공개 취소
                </button>
              )}
              {open.status === 'HIDDEN' ? (
                <button type="button" className="btn btn-sm btn-ghost" disabled={busy} onClick={() => act(`/api/me/letters/${open.id}/unhide`)}>
                  꺼내기
                </button>
              ) : (
                <button type="button" className="btn btn-sm btn-ghost" disabled={busy} onClick={() => act(`/api/me/letters/${open.id}/hide`)}>
                  <EyeOff size={14} />
                  숨기기
                </button>
              )}
              <button type="button" className="btn btn-sm btn-ghost" onClick={() => setCardFor(open)}>
                <Image size={14} />
                카드 저장
              </button>
              <button
                type="button"
                className="btn btn-sm btn-ghost"
                disabled={busy}
                onClick={() => {
                  if (window.confirm('이 편지를 지울까요? 되돌릴 수 없어요.')) void act(`/api/me/letters/${open.id}/delete`)
                }}
              >
                <Trash2 size={14} />
                지우기
              </button>
              <button type="button" className="btn btn-sm btn-ghost" style={{ marginLeft: 'auto' }} onClick={() => setReportFor(open)}>
                <Flag size={14} />
                신고
              </button>
            </>
          )
        }
      />

      <CardSaveModal
        open={cardFor !== null}
        onClose={() => setCardFor(null)}
        title="카드 저장"
        lead="인스타그램 스토리에는 세로, 피드·메신저에는 가로가 잘 맞아요."
        base={`/me/letters/${cardFor?.id}`}
        shareUrl={data.shareUrl}
        box={box.slug}
        kind="letter"
      />

      <CardSaveModal
        open={boxCardOpen}
        onClose={() => {
          setBoxCardOpen(false)
          setBoxCardGuide(false)
        }}
        title={boxCardGuide ? '뮤직박스를 만들었어요' : '박스 카드 저장'}
        lead={boxCardGuide ? '스토리에 올려 두면 친구들이 링크를 눌러 노래를 보내요.' : '스토리에 올리고 링크 스티커로 박스 링크를 붙여 주세요.'}
        guide={boxCardGuide}
        base={`/me/boxes/${box.id}`}
        shareUrl={data.shareUrl}
        box={box.slug}
        kind="box"
      />

      <ReportModal
        open={reportFor !== null}
        onClose={() => setReportFor(null)}
        reasons={data.reasons}
        mode="owner"
        canBlock={reportFor?.canBlock}
        busy={busy}
        onSubmit={(v) => reportFor && act(`/api/me/letters/${reportFor.id}/report`, { reason: v.reason, detail: v.detail, alsoBlock: v.alsoBlock })}
        onBlockOnly={() => reportFor && act(`/api/me/letters/${reportFor.id}/block-sender`, { hideOthers: true })}
      />
    </div>
  )
}
