import { useCallback, useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { api, ApiError } from '../../api'
import type { AdminReports as Data, Notice } from '../../types'
import { Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'

export default function Reports() {
  const { toast } = useToast()
  const [params, setParams] = useSearchParams()
  const status = params.get('status') || 'open'
  const [d, setD] = useState<Data | null>(null)
  const [action, setAction] = useState<Record<number, string>>({})
  const [note, setNote] = useState<Record<number, string>>({})

  const load = useCallback(
    () => api<Data>(`/api/admin/reports?status=${status}`).then(setD).catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err')),
    [status, toast],
  )
  useEffect(() => {
    void load()
  }, [load])

  if (!d) return <div className="wrap wrap-wide"><Spinner /></div>

  async function act(id: number) {
    if (!window.confirm('이 조치를 적용할까요?')) return
    try {
      const r = await api<Notice>(`/api/admin/reports/${id}/action`, { method: 'POST', body: { action: action[id] ?? d!.actions[0].name, note: note[id] ?? '' } })
      toast(r.notice)
      void load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '처리하지 못했어요.', 'err')
    }
  }

  return (
    <div className="wrap wrap-wide stack-lg">
      <h1>신고</h1>
      <AdminNav />
      <div className="row-wrap">
        <button type="button" className={`btn btn-sm${d.open ? ' btn-primary' : ''}`} onClick={() => setParams({})}>
          미처리
        </button>
        <button type="button" className={`btn btn-sm${!d.open ? ' btn-primary' : ''}`} onClick={() => setParams({ status: 'all' })}>
          최근 전체
        </button>
      </div>
      {d.reports.length === 0 ? (
        <p className="empty">신고가 없어요.</p>
      ) : (
        <div className="table-wrap">
          <table className="data">
            <thead>
              <tr>
                <th>#</th>
                <th>접수</th>
                <th>사유</th>
                <th>신고자</th>
                <th>내용(스냅샷)</th>
                <th>발신자</th>
                <th>상태</th>
                <th>조치</th>
              </tr>
            </thead>
            <tbody>
              {d.reports.map((r) => (
                <tr key={r.id}>
                  <td className="num">{r.id}</td>
                  <td>
                    {r.createdAt}
                    <br />
                    <span className="tiny muted">{r.createdRel}</span>
                  </td>
                  <td>{r.reason}</td>
                  <td>
                    {r.reporterType === 'MEMBER' ? '수신자' : '공개'}
                    {r.reporterType === 'PUBLIC' && r.reporterMemberId && (
                      <>
                        <br />
                        <span className="tiny muted">회원 #{r.reporterMemberId}</span>
                      </>
                    )}
                    {r.contactEmail && (
                      <>
                        <br />
                        <span className="tiny muted">{r.contactEmail}</span>
                      </>
                    )}
                  </td>
                  <td style={{ maxWidth: 320 }}>
                    <Link className="mono" to={`/admin/letters/${r.letterPublicId}`}>
                      {r.letterPublicId}
                    </Link>
                    <br />
                    {r.messageSnapshot && <span>{r.messageSnapshot}</span>}
                    {r.nicknameSnapshot && <span className="muted"> (별명 {r.nicknameSnapshot})</span>}
                    <br />
                    {r.videoId && (
                      <a className="tiny" href={`https://www.youtube.com/watch?v=${r.videoId}`} target="_blank" rel="noopener">
                        {r.videoId}
                      </a>
                    )}
                    {r.songSnapshot && <span className="tiny"> 노래: {r.songSnapshot}</span>}
                    {r.detail && <p className="tiny muted">상세: {r.detail}</p>}
                  </td>
                  <td>
                    <span className="mono">{r.senderHash}</span>
                    <br />
                    <span className={`tiny${r.senderCount >= 3 ? ' danger-text' : ''}`}>신고 {r.senderCount}건</span>
                  </td>
                  <td>
                    {r.status}
                    {r.action && <span className="tiny muted"> · {r.action}</span>}
                    {r.tempBlockUntil && <p className="tiny muted">만료 {r.tempBlockUntil}</p>}
                  </td>
                  <td>
                    {r.status === 'OPEN' ? (
                      <div className="stack" style={{ minWidth: 180 }}>
                        <select className="select" value={action[r.id] ?? d.actions[0].name} onChange={(e) => setAction({ ...action, [r.id]: e.target.value })}>
                          {d.actions.map((a) => (
                            <option key={a.name} value={a.name}>
                              {a.label}
                            </option>
                          ))}
                        </select>
                        <input className="input" maxLength={500} placeholder="메모(선택)" value={note[r.id] ?? ''} onChange={(e) => setNote({ ...note, [r.id]: e.target.value })} />
                        <button type="button" className="btn btn-xs btn-primary" onClick={() => act(r.id)}>
                          적용
                        </button>
                      </div>
                    ) : (
                      r.adminNote && <span className="tiny muted">{r.adminNote}</span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  )
}
