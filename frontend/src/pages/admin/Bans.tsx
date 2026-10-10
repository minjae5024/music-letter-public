import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, ApiError } from '../../api'
import type { AdminBans, Notice } from '../../types'
import { Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'

export default function Bans() {
  const { toast } = useToast()
  const [d, setD] = useState<AdminBans | null>(null)
  const load = useCallback(() => api<AdminBans>('/api/admin/sender-bans').then(setD).catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err')), [toast])
  useEffect(() => {
    void load()
  }, [load])
  if (!d) return <div className="wrap wrap-wide"><Spinner /></div>

  async function lift(id: number) {
    if (!window.confirm('이 차단을 풀까요?')) return
    try {
      const r = await api<Notice>(`/api/admin/sender-bans/${id}/lift`, { method: 'POST' })
      toast(r.notice)
      void load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '처리하지 못했어요.', 'err')
    }
  }

  return (
    <div className="wrap wrap-wide stack-lg">
      <h1>발신자 차단</h1>
      <AdminNav />
      <p className="small muted">편지 화면의 '보낸 사람 막기'로 더해요. 막힌 사람에게는 보내기가 성공한 것처럼 보이고, 1년이 지나면 정리 잡이 지워요.</p>
      {d.bans.length === 0 ? (
        <p className="empty">막은 발신자가 없어요.</p>
      ) : (
        <div className="table-wrap">
          <table className="data">
            <thead>
              <tr>
                <th>#</th>
                <th>발신자 해시</th>
                <th>본 편지</th>
                <th>메모</th>
                <th>막은 시각</th>
                <th>만료</th>
                <th></th>
              </tr>
            </thead>
            <tbody>
              {d.bans.map((b) => (
                <tr key={b.id}>
                  <td className="num">{b.id}</td>
                  <td className="mono">{b.senderHash}</td>
                  <td>
                    {b.letterPublicId ? (
                      <Link className="mono" to={`/admin/letters/${b.letterPublicId}`}>
                        {b.letterPublicId}
                      </Link>
                    ) : (
                      '-'
                    )}
                  </td>
                  <td>{b.note ?? '-'}</td>
                  <td>{b.createdAt}</td>
                  <td>{b.expiresAt}</td>
                  <td>
                    <button type="button" className="btn btn-xs" onClick={() => lift(b.id)}>
                      풀기
                    </button>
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
