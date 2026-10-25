import { useCallback, useEffect, useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import { api, ApiError } from '../../api'
import type { AdminBox, Notice } from '../../types'
import { Pager, Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'
import ErrorPage from '../ErrorPage'

export default function BoxDetail() {
  const { slug = '' } = useParams()
  const [params, setParams] = useSearchParams()
  const page = Number(params.get('page') || 0)
  const { toast } = useToast()
  const [d, setD] = useState<AdminBox | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [note, setNote] = useState('')
  const load = useCallback(
    () => api<AdminBox>(`/api/admin/boxes/${slug}?page=${page}`).then(setD).catch((e) => setError(e instanceof ApiError ? e : new ApiError(500, 'ERROR', ''))),
    [slug, page],
  )
  useEffect(() => {
    void load()
  }, [load])
  if (error) return <ErrorPage status={error.status} message={error.message} />
  if (!d) return <div className="wrap wrap-wide"><Spinner /></div>
  const { box } = d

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
    ['상태', <>{box.status}{box.suspended && <span className="danger-text"> · 정지됨</span>}{box.paused && <span className="muted"> · 주인이 받기 멈춤</span>}</>],
    ['제목', box.status === 'ACTIVE' ? <a href={`/b/${box.slug}`} target="_blank" rel="noopener">{box.title}</a> : box.title || '-'],
    ['소개', box.description ?? '-'],
    ['주인 회원 번호', box.memberId ?? '-'],
    ['편지', `${box.letterCount}통 · 공개 ${box.publishedCount}곡`],
    ['여는 날', box.sealUntil ?? '-'],
    ['만든 시각', box.createdAt],
  ]

  return (
    <div className="wrap wrap-wide stack-lg">
      <h1>
        박스 <span className="mono">{box.slug}</span>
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

      {box.status === 'ACTIVE' && (
        <section className="card stack">
          <h2>박스 정지</h2>
          <p className="small muted">정지하면 공개 페이지·보내기·카드가 닫혀요. 주인은 수신함을 그대로 봐요.</p>
          <input className="input" maxLength={200} aria-label="조치 메모" placeholder="메모(선택)" value={note} onChange={(e) => setNote(e.target.value)} />
          <div>
            {box.suspended ? (
              <button type="button" className="btn" onClick={() => act(`/api/admin/boxes/${box.slug}/unsuspend`, '박스 정지를 풀까요?')}>
                정지 풀기
              </button>
            ) : (
              <button type="button" className="btn btn-danger" onClick={() => act(`/api/admin/boxes/${box.slug}/suspend`, '이 박스를 정지할까요?')}>
                박스 정지
              </button>
            )}
          </div>
        </section>
      )}

      <section className="stack">
        <h2>편지</h2>
        {d.letters.length === 0 ? (
          <p className="empty">편지가 없어요.</p>
        ) : (
          <div className="table-wrap">
            <table className="data">
              <thead>
                <tr>
                  <th>n통째</th>
                  <th>편지</th>
                  <th>상태</th>
                  <th>노래·메시지</th>
                  <th>발신자</th>
                  <th>도착</th>
                </tr>
              </thead>
              <tbody>
                {d.letters.map((l) => (
                  <tr key={l.id}>
                    <td className="num">{l.seqNo}</td>
                    <td>
                      <Link className="mono" to={`/admin/letters/${l.publicId}`}>
                        {l.publicId}
                      </Link>
                    </td>
                    <td>{l.status}</td>
                    <td style={{ maxWidth: 320 }}>
                      {l.song ?? '-'}
                      {l.message && <p className="tiny">{l.message}</p>}
                      {l.nickname && <span className="tiny muted">별명 {l.nickname}</span>}
                    </td>
                    <td className="mono">{l.senderHash}</td>
                    <td>{l.createdAt}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <Pager page={d.page} totalPages={d.totalPages} onPage={(p) => setParams(p > 0 ? { page: String(p) } : {})} />
      </section>

      {d.actions.length > 0 && (
        <section className="stack">
          <h2>조치 기록</h2>
          <div className="table-wrap">
            <table className="data">
              <thead>
                <tr>
                  <th>시각</th>
                  <th>조치</th>
                  <th>대상 편지</th>
                  <th>관리자</th>
                  <th>메모</th>
                </tr>
              </thead>
              <tbody>
                {d.actions.map((a, i) => (
                  <tr key={i}>
                    <td>{a.at}</td>
                    <td>{a.action}</td>
                    <td className="mono">{a.letter ?? '-'}</td>
                    <td className="num">{a.adminMemberId ?? '-'}</td>
                    <td>{a.note ?? '-'}</td>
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
