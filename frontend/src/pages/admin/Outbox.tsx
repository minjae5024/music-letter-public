import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { api, ApiError } from '../../api'
import type { AdminOutbox as Data, Notice } from '../../types'
import { Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'

export default function Outbox() {
  const { toast } = useToast()
  const [params, setParams] = useSearchParams()
  const status = params.get('status') || 'FAILED'
  const [d, setD] = useState<Data | null>(null)
  const load = useCallback(
    () => api<Data>(`/api/admin/outbox?status=${status}`).then(setD).catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err')),
    [status, toast],
  )
  useEffect(() => {
    void load()
  }, [load])
  if (!d) return <div className="wrap wrap-wide"><Spinner /></div>
  return (
    <div className="wrap wrap-wide stack-lg">
      <h1>알림 아웃박스</h1>
      <AdminNav />
      <div className="row-wrap">
        {d.statuses.map((s) => (
          <button key={s} type="button" className={`btn btn-sm${s === d.status ? ' btn-primary' : ''}`} onClick={() => setParams({ status: s })}>
            {s}
          </button>
        ))}
      </div>
      {d.rows.length === 0 ? (
        <p className="empty">해당 상태의 알림이 없어요.</p>
      ) : (
        <div className="table-wrap">
          <table className="data">
            <thead>
              <tr>
                <th>#</th>
                <th>생성</th>
                <th>채널</th>
                <th>종류</th>
                <th>회원</th>
                <th>시도</th>
                <th>다음 시도</th>
                <th>마지막 오류</th>
                <th></th>
              </tr>
            </thead>
            <tbody>
              {d.rows.map((o) => (
                <tr key={o.id}>
                  <td className="num">{o.id}</td>
                  <td>{o.createdAt}</td>
                  <td>{o.channel}</td>
                  <td>{o.type}</td>
                  <td>{o.memberId ?? '-'}</td>
                  <td className="num">{o.attempts}</td>
                  <td>{o.nextAttemptAt ?? '-'}</td>
                  <td className="tiny" style={{ maxWidth: 280 }}>
                    {o.lastError ?? '-'}
                  </td>
                  <td>
                    {(o.status === 'FAILED' || o.status === 'PENDING') && (
                      <button
                        type="button"
                        className="btn btn-xs"
                        onClick={async () => {
                          try {
                            const r = await api<Notice>(`/api/admin/outbox/${o.id}/retry`, { method: 'POST' })
                            toast(r.notice)
                            void load()
                          } catch (e) {
                            // 메일이 꺼져 있는 EMAIL 행은 서버가 400 MAIL_DISABLED 로 거부한다.
                            toast(e instanceof ApiError ? e.message : '다시 보내지 못했어요.', 'err')
                          }
                        }}
                      >
                        다시 보내기
                      </button>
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
