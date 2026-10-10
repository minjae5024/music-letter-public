import { useEffect, useState } from 'react'
import { api, ApiError } from '../../api'
import type { AdminJob, Notice } from '../../types'
import { Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'

export default function Jobs() {
  const { toast } = useToast()
  const [jobs, setJobs] = useState<AdminJob[] | null>(null)
  const load = () => api<{ jobs: AdminJob[] }>('/api/admin/jobs').then((r) => setJobs(r.jobs)).catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err'))
  useEffect(() => {
    void load()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])
  if (!jobs) return <div className="wrap wrap-wide"><Spinner /></div>
  return (
    <div className="wrap wrap-wide stack-lg">
      <h1>배치 잡</h1>
      <AdminNav />
      <p className="small muted">스케줄: 봉인 개봉 1분 · 알림 10초 · 쿼터 기록 10분 · 일일 집계 00:10 · 영상 정보 갱신 04:30 · 카카오 토큰 05:00 · 보관 기간 정리 05:30 · 디스코드 요약 09:00 · 임시조치 알림 09:05 · 저녁 요약 21:00 (KST)</p>
      <div className="table-wrap">
        <table className="data">
          <thead>
            <tr>
              <th>잡</th>
              <th>코드</th>
              <th>마지막 성공</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            {jobs.map((j) => (
              <tr key={j.code}>
                <td>{j.label}</td>
                <td className="mono">{j.code}</td>
                <td>{j.lastSuccess ? `${j.lastSuccess} (${j.lastSuccessRel})` : '기록 없음'}</td>
                <td>
                  <button
                    type="button"
                    className="btn btn-xs"
                    onClick={async () => {
                      if (!window.confirm(`${j.label} 작업을 지금 실행할까요?`)) return
                      try {
                        const r = await api<Notice>(`/api/admin/jobs/${j.code}/run`, { method: 'POST' })
                        toast(r.notice)
                        void load()
                      } catch (e) {
                        toast(e instanceof ApiError ? e.message : '실패했어요.', 'err')
                      }
                    }}
                  >
                    지금 실행
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}
