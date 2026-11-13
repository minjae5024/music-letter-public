import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api, ApiError } from '../../api'
import type { AdminDashboard as Data, Notice } from '../../types'
import { Spinner } from '../../components/Ui'
import { useToast } from '../../components/Toast'
import AdminNav from './AdminNav'

function pct(used: number, limit: number) {
  return limit <= 0 ? 0 : Math.min(100, Math.round((used * 100) / limit))
}

export default function Dashboard() {
  const { toast } = useToast()
  const navigate = useNavigate()
  const [lookup, setLookup] = useState('')
  const [d, setD] = useState<Data | null>(null)
  const load = () => api<Data>('/api/admin/dashboard').then(setD).catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err'))
  useEffect(() => {
    void load()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])
  if (!d) return <div className="wrap wrap-wide"><Spinner /></div>
  const t = d.todayCounts
  const y = d.yesterdayCounts
  return (
    <div className="wrap wrap-wide stack-lg">
      <div className="row between">
        <h1>관리</h1>
        <span className="small muted">{d.today} (KST)</span>
      </div>
      <AdminNav />

      <form
        className="search-row"
        onSubmit={(e) => {
          e.preventDefault()
          const v = lookup.trim()
          const letter = v.toUpperCase().match(/[0-9A-HJKMNP-TV-Z]{26}/)
          const box = v.match(/\/b\/([A-Za-z0-9]{8})/) ?? v.match(/^([A-Za-z0-9]{8})$/)
          if (letter) navigate(`/admin/letters/${letter[0]}`)
          else if (box) navigate(`/admin/boxes/${box[1]}`)
          else toast('박스 주소나 편지 주소를 넣어 주세요.', 'err')
        }}
      >
        <input className="input" aria-label="박스나 편지 찾기" value={lookup} onChange={(e) => setLookup(e.target.value)} placeholder="박스 주소(/b/...)나 편지 주소" />
        <button className="btn" type="submit">
          찾기
        </button>
      </form>

      {d.tempBlocks.length > 0 && (
        <section className="stack">
          <h2>결정이 필요한 임시조치</h2>
          <div className="table-wrap">
            <table className="data">
              <thead>
                <tr>
                  <th>편지</th>
                  <th>만료</th>
                </tr>
              </thead>
              <tbody>
                {d.tempBlocks.map((t) => (
                  <tr key={t.publicId}>
                    <td>
                      <Link className="mono" to={`/admin/letters/${t.publicId}`}>
                        {t.publicId}
                      </Link>
                    </td>
                    <td className={t.expired ? 'fail' : ''}>{t.expired ? `만료됨 (${t.until})` : t.until}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}

      <section className="stack">
        <h2>오늘</h2>
        <div className="kpis">
          {[
            ['letters_sent', '편지'],
            ['senders_unique', '발신자'],
            ['box_view_actors', '박스 방문자'],
            ['boxes_created', '박스 생성'],
            ['members_created', '가입'],
            ['reports_created', '신고'],
            ['filter_blocked', '필터 차단'],
            ['ratelimit_hits', '발신 제한'],
          ].map(([k, label]) => (
            <div className="kpi" key={k}>
              <div className="v">{t[k] ?? 0}</div>
              <div className="k">{label}</div>
            </div>
          ))}
        </div>
        <p className="small muted">
          어제: 편지 {y.letters_sent ?? 0} · 박스 생성 {y.boxes_created ?? 0} · 신고 {y.reports_created ?? 0}
        </p>
      </section>

      <section className="stack">
        <h2>예산과 상태</h2>
        <div className="kpis">
          <div className="kpi">
            <div className="v">
              {d.searchUsed}
              <span className="small muted"> / {d.searchLimit}</span>
            </div>
            <div className="k">
              유튜브 검색(태평양 시간 기준) {d.searchOff && <span className="danger-text">오늘 꺼짐</span>}
            </div>
            <div className="gauge">
              <i className={d.searchUsed >= d.searchLimit * 0.8 ? 'hot' : ''} style={{ width: `${pct(d.searchUsed, d.searchLimit)}%` }} />
            </div>
          </div>
          <div className="kpi">
            <div className="v">
              {d.unitsUsed}
              <span className="small muted"> / {d.unitsLimit}</span>
            </div>
            <div className="k">videos.list 유닛</div>
            <div className="gauge">
              <i style={{ width: `${pct(d.unitsUsed, d.unitsLimit)}%` }} />
            </div>
          </div>
          <div className="kpi">
            {/* 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 예산 대신 '꺼짐'을 쓰고 게이지는 그리지 않는다. */}
            {d.mailMode === 'disabled' ? (
              <div className="v">꺼짐</div>
            ) : (
              <div className="v">
                {d.mailUsed}
                <span className="small muted"> / {d.mailLimit}</span>
              </div>
            )}
            <div className="k">최근 24시간 메일</div>
            {d.mailMode !== 'disabled' && (
              <div className="gauge">
                <i className={d.mailUsed >= 400 ? 'hot' : ''} style={{ width: `${pct(d.mailUsed, d.mailLimit)}%` }} />
              </div>
            )}
          </div>
          <div className="kpi">
            <div className="v">{d.outboxPending}</div>
            <div className="k">알림 대기</div>
          </div>
          <div className="kpi">
            <div className="v">{d.outboxFailed}</div>
            <div className="k">
              <Link to="/admin/outbox?status=FAILED">알림 실패</Link>
            </div>
          </div>
          <div className="kpi">
            <div className="v">{d.reportsOpen}</div>
            <div className="k">
              <Link to="/admin/reports">미처리 신고</Link>
            </div>
          </div>
          <div className="kpi">
            <div className="v">{d.kakaoFailing}</div>
            <div className="k">카카오 토큰 실패</div>
          </div>
          <div className="kpi">
            <div className="v">{d.cardBytes}</div>
            <div className="k">카드 캐시</div>
          </div>
        </div>
        <p className="small muted">
          회원 {d.members} · 활성 박스 {d.activeBoxes} · 편지 행 {d.letters} · 모드: YouTube <span className="mono">{d.youtubeMode}</span>, 카카오 <span className="mono">{d.kakaoMode}</span>, 메일{' '}
          <span className="mono">{d.mailMode}</span>
        </p>
      </section>

      <section className="stack">
        <h2>
          2주 검증 신호 <span className="small muted">(최근 14일)</span>
        </h2>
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
                  <td>
                    {s.name}
                    <br />
                    <span className="tiny muted">{s.formula}</span>
                  </td>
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
        <div className="row between">
          <h2>잡 마지막 성공</h2>
          <Link className="btn btn-sm" to="/admin/jobs">
            잡 관리
          </Link>
        </div>
        <div className="table-wrap">
          <table className="data">
            <thead>
              <tr>
                <th>잡</th>
                <th>마지막 성공</th>
              </tr>
            </thead>
            <tbody>
              {d.jobs.map((j) => (
                <tr key={j.code}>
                  <td>{j.label}</td>
                  <td>{j.lastSuccess ? `${j.lastSuccessRel} (${j.lastSuccess})` : '기록 없음'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      <section className="card stack">
        <h2>금칙어</h2>
        <p className="small muted">
          {d.bannedWordCount}개 · <span className="mono">{d.bannedWordSource}</span>
        </p>
        <div>
          <button
            type="button"
            className="btn btn-sm"
            onClick={async () => {
              const r = await api<Notice>('/api/admin/banned-words/reload', { method: 'POST' })
              toast(r.notice)
              void load()
            }}
          >
            다시 읽기
          </button>
        </div>
      </section>
    </div>
  )
}
