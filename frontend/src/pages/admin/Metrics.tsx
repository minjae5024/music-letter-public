import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { api, ApiError } from '../../api'
import type { AdminMetrics as Data } from '../../types'
import { Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'

export default function Metrics() {
  const { toast } = useToast()
  const [params, setParams] = useSearchParams()
  const from = params.get('from') || ''
  const to = params.get('to') || ''
  const [d, setD] = useState<Data | null>(null)
  const [f, setF] = useState(from)
  const [t, setT] = useState(to)
  useEffect(() => {
    const q = new URLSearchParams()
    if (from) q.set('from', from)
    if (to) q.set('to', to)
    api<Data>(`/api/admin/metrics?${q}`)
      .then((r) => {
        setD(r)
        setF(r.from)
        setT(r.to)
      })
      .catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err'))
  }, [from, to, toast])
  if (!d) return <div className="wrap wrap-wide"><Spinner /></div>
  return (
    <div className="wrap wrap-wide stack-lg">
      <h1>일일 지표</h1>
      <AdminNav />
      <form
        className="row-wrap"
        onSubmit={(e) => {
          e.preventDefault()
          setParams({ from: f, to: t })
        }}
      >
        <input className="input" type="date" value={f} onChange={(e) => setF(e.target.value)} style={{ maxWidth: 180 }} />
        <span className="muted">~</span>
        <input className="input" type="date" value={t} onChange={(e) => setT(e.target.value)} style={{ maxWidth: 180 }} />
        <button className="btn btn-sm" type="submit">
          보기
        </button>
        <a className="btn btn-sm btn-ghost" href={`/api/admin/metrics.csv?from=${d.from}&to=${d.to}`}>
          CSV
        </a>
      </form>
      <section className="stack">
        <h2>검증 신호</h2>
        <div className="table-wrap">
          <table className="data">
            <thead>
              <tr>
                <th>신호</th>
                <th>값</th>
                <th>기준</th>
                <th>판정</th>
              </tr>
            </thead>
            <tbody>
              {d.signals.map((s) => (
                <tr key={s.name}>
                  <td>{s.name}</td>
                  <td className="num">{s.display}</td>
                  <td className="num">{s.threshold}</td>
                  <td className={s.pass ? 'pass' : 'fail'}>{s.pass ? '통과' : '미달·부족'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
      <section className="stack">
        <h2>
          날짜별 <span className="small muted">(00:10에 전날 집계)</span>
        </h2>
        {d.rows.length === 0 ? (
          <p className="empty">집계된 날이 없어요. 잡 화면에서 '일일 집계'를 실행할 수 있어요.</p>
        ) : (
          <div className="table-wrap">
            <table className="data">
              <thead>
                <tr>
                  <th>날짜</th>
                  {d.columns.map((c) => (
                    <th key={c} className="num">
                      {c}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {d.rows.map((r) => (
                  <tr key={String(r.metric_date)}>
                    <td>{String(r.metric_date)}</td>
                    {d.columns.map((c) => (
                      <td key={c} className="num">
                        {r[c] ?? 0}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </div>
  )
}
