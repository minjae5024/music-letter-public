import { useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { CalendarClock, Gift } from 'lucide-react'
import { api, ApiError } from '../api'
import { currentUtm } from '../attribution'
import { Back, Seg } from '../components/Ui'
import { season } from '../season'

function toInput(d: Date) {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`
}

export default function BoxNew() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  // 시즌 박스(크리스마스·새해 0시). 보낸 사람 완료 화면에서 ?preset= 으로 오면 고른 채로 연다.
  const [s] = useState(() => season())
  const preset = s && params.get('preset') === s.key ? s : null
  const [title, setTitle] = useState(preset?.title ?? '')
  const [description, setDescription] = useState('')
  const [sealMode, setSealMode] = useState<'none' | 'date'>(preset ? 'date' : 'none')
  const [sealUntil, setSealUntil] = useState(() => {
    if (preset) return preset.until
    const d = new Date(Date.now() + 7 * 24 * 3600 * 1000)
    d.setMinutes(0, 0, 0)
    return toInput(d)
  })
  // 여는 날이 시즌 안(크리스마스면 24·25일)이면 눌린 모습. 미리 채운 시각을 바꿔도 그날 안이면 그대로다.
  const seasonOn = !!s && sealMode === 'date' && s.covers(sealUntil)

  function pickSeason() {
    if (!s) return
    if (!title.trim()) setTitle(s.title)
    setSealMode('date')
    if (!s.covers(sealUntil)) setSealUntil(s.until)
  }
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const minSeal = toInput(new Date(Date.now() + 65 * 60 * 1000))

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      const r = await api<{ id: number }>('/api/me/boxes', { method: 'POST', body: { title, description, sealMode, sealUntil: sealMode === 'date' ? sealUntil : null, ...currentUtm() } })
      navigate(`/me/boxes/${r.id}?created=1`)
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '만들지 못했어요.')
      setBusy(false)
    }
  }

  return (
    <div className="wrap stack-lg">
      <Back to="/me">내 뮤직박스</Back>
      <div>
        <h1>새 뮤직박스</h1>
      </div>
      {error && (
        <div className="notice err" role="alert">
          {error}
        </div>
      )}
      <form className="composer" onSubmit={submit}>
        {s && (
          <button type="button" className={`season-pick${seasonOn ? ' on' : ''}`} aria-pressed={seasonOn} onClick={pickSeason}>
            <Gift size={20} aria-hidden="true" />
            <span>
              <b>{s.button}</b>
              <span>{s.help}</span>
            </span>
          </button>
        )}
        <label className="field">
          <span className="label">제목</span>
          <input className="input" value={title} maxLength={30} required onChange={(e) => setTitle(e.target.value)} placeholder="예: 출근길에 들을 노래" />
        </label>
        <label className="field">
          <span className="label">
            소개<span className="opt">선택</span>
          </span>
          <input className="input" value={description} maxLength={80} onChange={(e) => setDescription(e.target.value)} placeholder="노래를 보내 줄 친구에게 한마디" />
        </label>
        <div>
          <p className="label">
            <span className="row" style={{ gap: 6 }}>
              <CalendarClock size={14} className="accent" />
              여는 날
            </span>
          </p>
          <Seg
            label="여는 날"
            value={sealMode}
            options={[
              { value: 'none', label: '바로 열기' },
              { value: 'date', label: '날짜 정해 두기' },
            ]}
            onChange={setSealMode}
          />
          {sealMode === 'date' && (
            <div style={{ marginTop: 8 }}>
              <input className="input" type="datetime-local" value={sealUntil} min={minSeal} onChange={(e) => setSealUntil(e.target.value)} />
              <p className="help">그날까지는 편지가 몇 통 왔는지만 보여요. 지금부터 1시간 뒤부터 1년 안으로 정할 수 있어요.</p>
            </div>
          )}
        </div>
        <button className="btn btn-primary btn-lg btn-block" type="submit" disabled={busy}>
          만들기
        </button>
      </form>
    </div>
  )
}
