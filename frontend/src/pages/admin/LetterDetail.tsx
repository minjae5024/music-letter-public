import { useCallback, useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, ApiError } from '../../api'
import type { AdminLetter, Notice } from '../../types'
import { Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'
import ErrorPage from '../ErrorPage'

export default function LetterDetail() {
  const { publicId = '' } = useParams()
  const { toast } = useToast()
  const [d, setD] = useState<AdminLetter | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [note, setNote] = useState('')
  const load = useCallback(() => api<AdminLetter>(`/api/admin/letters/${publicId}`).then(setD).catch((e) => setError(e instanceof ApiError ? e : new ApiError(500, 'ERROR', ''))), [publicId])
  useEffect(() => {
    void load()
  }, [load])
  if (error) return <ErrorPage status={error.status} message={error.message} />
  if (!d) return <div className="wrap wrap-wide"><Spinner /></div>

  async function act(path: string, question: string) {
    if (!window.confirm(question)) return
    try {
      const r = await api<Notice>(path, { method: 'POST', body: { note } })
      toast(r.notice)
      setNote('')
      void load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '처리하지 못했어요.', 'err')
    }
  }

  const rows: [string, React.ReactNode][] = [
    ['상태', d.status],
    ...(d.adminBlockUntil ? ([['임시조치 만료', d.adminBlockUntil]] as [string, React.ReactNode][]) : []),
    ...(d.reviewHoldAt
      ? ([['검토 중', `${d.reviewHoldAt}에 공개 자동 취소 · 조치하거나 남은 신고를 모두 기각하면 풀려요`]] as [string, React.ReactNode][])
      : []),
    [
      '박스',
      d.box ? (
        <>
          <Link to={`/admin/boxes/${d.box.slug}`}>{`${d.box.title} (${d.box.slug})`}</Link>
          {d.box.suspended && <span className="danger-text"> 정지됨</span>}
          {!d.box.active && <span className="muted"> 지운 박스</span>}
        </>
      ) : (
        '-'
      ),
    ],
    ['n통째', d.seqNo],
    [
      '노래',
      d.hasVideo ? (
        <>
          <a href={d.youtubeUrl} target="_blank" rel="noopener">
            {d.videoId}
          </a>{' '}
          · {d.videoTitle} · <span className="muted">{d.channelTitle}</span>
        </>
      ) : (
        <>
          {d.songLine} <span className="muted">(직접 적음)</span>
        </>
      ),
    ],
    ['메시지', <span style={{ whiteSpace: 'pre-line' }}>{d.message ?? '-'}</span>],
    ['별명', d.nickname ?? '-'],
    ['보낸 시각', d.createdAt],
    [
      '발신자 해시',
      <>
        <span className="mono">{d.senderHash}</span> · 편지 {d.senderLetters}통 · 신고 {d.senderReports}건
        {d.senderBanned && <span className="danger-text"> · 모든 박스에서 막힘</span>}
      </>,
    ],
    ['IP 해시', <span className="mono">{d.ipHash}</span>],
    ['UA', <span className="tiny">{d.userAgent ?? '-'}</span>],
  ]

  return (
    <div className="wrap wrap-wide stack-lg">
      <h1>
        편지 <span className="mono">{d.publicId}</span>
      </h1>
      <AdminNav />
      <div className="table-wrap">
        <table className="data">
          <tbody>
            {rows.map(([k, v]) => (
              <tr key={k}>
                <th>{k}</th>
                <td>{v}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {d.status !== 'DELETED' && (
        <section className="card stack">
          <h2>직접 조치</h2>
          <input className="input" maxLength={200} aria-label="조치 메모" placeholder="메모(선택)" value={note} onChange={(e) => setNote(e.target.value)} />
          <div className="row-wrap">
            {d.status === 'ADMIN_BLOCKED' && (
              <button type="button" className="btn" onClick={() => act(`/api/admin/letters/${d.id}/restore`, '이 편지를 복원할까요? 조치 전에 숨겨져 있던 편지는 숨김으로 돌아가요.')}>
                복원
              </button>
            )}
            <button type="button" className="btn btn-danger" onClick={() => act(`/api/admin/letters/${d.id}/delete`, '이 편지를 지울까요? 되돌릴 수 없어요.')}>
              편지 삭제
            </button>
            {!d.senderBanned && d.senderHash !== '-' && (
              <button type="button" className="btn" onClick={() => act(`/api/admin/letters/${d.id}/ban-sender`, '이 편지를 보낸 사람을 모든 박스에서 1년 동안 막을까요?')}>
                보낸 사람 막기
              </button>
            )}
          </div>
        </section>
      )}
      {d.actions.length > 0 && (
        <section className="stack">
          <h2>조치 기록</h2>
          <div className="table-wrap">
            <table className="data">
              <thead>
                <tr>
                  <th>시각</th>
                  <th>조치</th>
                  <th>관리자</th>
                  <th>메모</th>
                </tr>
              </thead>
              <tbody>
                {d.actions.map((a, i) => (
                  <tr key={i}>
                    <td>{a.at}</td>
                    <td>{a.action}</td>
                    <td className="num">{a.adminMemberId ?? '-'}</td>
                    <td>{a.note ?? '-'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}
      {d.reports.length > 0 && (
        <section className="stack">
          <h2>이 편지의 신고</h2>
          <div className="table-wrap">
            <table className="data">
              <thead>
                <tr>
                  <th>#</th>
                  <th>접수</th>
                  <th>사유</th>
                  <th>상태</th>
                  <th>메모</th>
                </tr>
              </thead>
              <tbody>
                {d.reports.map((r) => (
                  <tr key={r.id}>
                    <td>{r.id}</td>
                    <td>{r.createdAt}</td>
                    <td>{r.reason}</td>
                    <td>
                      {r.status}
                      {r.action && ` · ${r.action}`}
                    </td>
                    <td>{r.adminNote ?? '-'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}
    </div>
  )
}
