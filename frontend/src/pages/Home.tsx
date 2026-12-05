import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { Gift, Plus, ShieldCheck } from 'lucide-react'
import { Emblem, Stamp } from '../components/Artwork'
import { useSession } from '../components/Session'
import { beacon } from '../api'
import { utmParams } from '../attribution'
import { StickyCta } from '../components/Ui'
import { AppIcon } from '../components/AppIcon'
import { SongArt } from '../components/Tiles'
import { songArt } from '../songArt'
import { season, type Season } from '../season'

/** art 는 알림 그림의 씨앗(제목·가수). 노래 그림(songArt.ts)과 같아 같은 노래는 수신함 타일과 같은 그림이다. */
type Notice = { art?: [string, string]; song: string; from: string; when: string; gift?: boolean }
type TileEx = { title: string; artist: string; from: string }
type DayEx = { at: string; what: string; how: string; arrived?: Notice }

/** 노래 알림: 줄에는 '제목 · 가수', 그림은 같은 제목·가수로 그린다. */
const songNotice = (title: string, artist: string, from: string, when: string): Notice => ({ art: [title, artist], song: `${title} · ${artist}`, from, when })

/** 잠금화면에 쌓인 알림 예시. 뒤에서 앞 순서. 실제 편지가 아니라 화면이 '예시'로 표시한다(가짜 편지 0). */
const NOTICES: Notice[] = [
  songNotice('우리의 밤은 당신의 낮보다 아름답다', '코요태', '익명이 보냈어요', '어제'),
  songNotice('봄날', '방탄소년단', "'옆자리'가 보냈어요", '2시간 전'),
  songNotice('밤편지', '아이유', '익명이 보냈어요 · 출근길에 들을 노래 3통째', '지금'),
]

/** 수신함 예시 타일. 썸네일 없는 직접 적은 노래의 모습(제목·가수로 그린 노래 그림). 가수는 그림의 씨앗으로만 쓴다. */
const TILES: TileEx[] = [
  { title: '밤편지', artist: '아이유', from: '익명' },
  { title: '봄날', artist: '방탄소년단', from: '옆자리' },
  { title: '우리의 밤은 당신의 낮보다 아름답다', artist: '코요태', from: '익명' },
  { title: '사건의 지평선', artist: '윤하', from: '익명' },
  { title: '너의 모든 순간', artist: '성시경', from: '동기' },
  { title: 'Supernova', artist: 'aespa', from: '익명' },
]

/** 하루의 기록 예시: 만들기부터 첫 편지까지. 시각은 예시다. 마지막 줄은 첫 화면에서 본 알림 그대로 도착한다. */
const DAY: DayEx[] = [
  { at: '20:12', what: '뮤직박스를 만들었어요', how: '로그인 한 번, 제목 한 줄. 원하면 타임캡슐처럼 여는 날도 정해요.' },
  { at: '20:13', what: '프로필에 링크를 걸었어요', how: '인스타·스레드 프로필이나 스토리 링크 스티커에 붙여요.' },
  { at: '23:41', what: '첫 편지가 도착했어요', how: '친구는 가입 없이 노래 제목 하나와 한 줄 편지만 적어요. 누가 보냈는지는 나도 몰라요.', arrived: NOTICES[2] },
]

/** 크리스마스 판의 수신함 예시 타일(제목만, 가사 없음). */
const XMAS_TILES: TileEx[] = [
  { title: 'Last Christmas', artist: 'Wham!', from: '익명' },
  { title: 'All I Want for Christmas Is You', artist: 'Mariah Carey', from: '옆자리' },
  { title: '크리스마스니까', artist: '성시경', from: '익명' },
  { title: '눈의 꽃', artist: '박효신', from: '익명' },
  { title: '첫눈처럼 너에게 가겠다', artist: '에일리', from: '동기' },
  { title: 'Santa Tell Me', artist: 'Ariana Grande', from: '익명' },
]

const TIME = new Intl.DateTimeFormat('ko-KR', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
const DATE = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'long' })
// 시즌 판의 여는 시각은 한국 시각으로 정해져 있어 한국 시각으로 적는다.
const KST_TIME = new Intl.DateTimeFormat('ko-KR', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: 'Asia/Seoul' })
const KST_DATE = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'long', timeZone: 'Asia/Seoul' })

/** 시즌 판의 내용. 잠금화면은 박스가 열리는 그 순간을 보여 주므로 시계를 여는 시각에 멈춘다. */
type SeasonLanding = {
  key: Season['key']
  opensAt: Date
  /** 제목 둘째 줄의 민트 강조("크리스마스", "새해 첫날"). 시각은 적지 않는다(본인 결정: 날짜만). */
  when: string
  /** 여는 날("12월 24일") */
  whenLong: string
  boxTitle: string
  cta: string
  notices: Notice[]
  tiles: TileEx[]
  dayTitle: string
  day: DayEx[]
  lights: boolean
}

function seasonLanding(s: Season): SeasonLanding {
  const opensAt = new Date(`${s.until}:00+09:00`)
  const eve = s.until.endsWith('-12-24T20:00')
  const xmas = s.key === 'xmas'
  const when = xmas ? '크리스마스' : '새해 첫날'
  const whenLong = xmas ? (eve ? '12월 24일' : '12월 25일') : '1월 1일'
  const boxTitle = xmas ? '크리스마스 플리' : '새해 첫 플리'
  const opened: Notice = {
    gift: true,
    song: '박스가 열렸어요',
    from: `${boxTitle} · 편지 14통을 확인해 보세요`,
    when: '지금',
  }
  return {
    key: s.key,
    opensAt,
    when,
    whenLong,
    boxTitle,
    cta: xmas ? '크리스마스 박스 만들기' : '새해 박스 만들기',
    // 여는 날을 정한 박스는 그날까지 노래를 보이지 않고 몇 통째인지만 알린다(MessageComposer 와 같은 말).
    notices: [
      // 열리기 전에는 노래를 보이지 않으므로 그림은 박스 제목으로 그린다(통마다 다르게).
      { art: [boxTitle, '13'], song: '13통째 편지가 도착했어요', from: `${boxTitle} · ${whenLong}에 열려요`, when: '어제' },
      { art: [boxTitle, '14'], song: '14통째 편지가 도착했어요', from: `${boxTitle} · ${whenLong}에 열려요`, when: '2시간 전' },
      opened,
    ],
    tiles: xmas ? XMAS_TILES : TILES,
    dayTitle: xmas ? '오늘 만들고, 크리스마스에 열어요' : '오늘 만들고, 새해 첫날 열어요',
    day: [
      { at: '오늘', what: `${xmas ? '크리스마스' : '새해'} 박스를 만들어요`, how: `여는 날은 ${whenLong}. 그때까지는 몇 통 왔는지만 보여요.` },
      { at: '오늘', what: '스토리에 박스 카드를 올려요', how: '카드에 링크 스티커를 붙이면 친구들이 눌러 노래를 보내요. 가입은 필요 없어요.' },
      { at: xmas ? (eve ? '12.24' : '12.25') : '1.1', what: '박스가 한꺼번에 열려요', how: '그동안 모인 노래와 편지를 그날 한꺼번에 들어요. 누가 보냈는지는 나도 몰라요.', arrived: opened },
    ],
    lights: xmas,
  }
}

/** 개발 서버에서만 ?at=2026-12-28 로 날짜를 바꿔 시즌 판을 미리 본다. */
function previewNow(): number {
  if (!import.meta.env.DEV) return Date.now()
  const at = new URLSearchParams(window.location.search).get('at')
  const t = at ? Date.parse(`${at}T12:00:00+09:00`) : NaN
  return Number.isNaN(t) ? Date.now() : t
}

/** 잠금화면의 시각은 진짜 지금 시각이다. 30초마다 다시 읽는다. */
function useClock() {
  const [now, setNow] = useState(() => new Date())
  useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), 30_000)
    return () => window.clearInterval(id)
  }, [])
  return now
}

/** 첫 화면 방문을 유입 단계로 한 번 센다(같은 탭에서 다시 와도 한 번). */
function useLandingBeacon() {
  useEffect(() => {
    try {
      if (sessionStorage.getItem('ml.landed')) return
      sessionStorage.setItem('ml.landed', '1')
    } catch {
      // 저장소를 못 쓰면 그대로 센다
    }
    beacon({ type: 'SOURCE_HIT', kind: 'landing', ...utmParams() })
  }, [])
}

// 전구 줄: 잠금화면 위 가장자리에 처진 전선 네 구간, 구간마다 전구 셋. 박스 스토리 카드의 크리스마스 판과 같은 색.
const BULB_COLORS = ['#e0606b', '#ecc877', '#63c792', '#f3ead7']
const WIRE: [number, number][][] = [
  [[-12, 4], [42, 40], [96, 6]],
  [[96, 6], [150, 42], [204, 6]],
  [[204, 6], [258, 40], [312, 6]],
  [[312, 6], [366, 42], [420, 4]],
]
const BULBS = WIRE.flatMap(([p0, c, p1], seg) =>
  [0.22, 0.5, 0.78].map((t, i) => {
    const x = (1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * c[0] + t ** 2 * p1[0]
    const y = (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * c[1] + t ** 2 * p1[1]
    const dx = 2 * (1 - t) * (c[0] - p0[0]) + 2 * t * (p1[0] - c[0])
    const dy = 2 * (1 - t) * (c[1] - p0[1]) + 2 * t * (p1[1] - c[1])
    const n = seg * 3 + i
    return { x, y, deg: (Math.atan2(dy, dx) * 180) / Math.PI, color: BULB_COLORS[(n + seg) % BULB_COLORS.length], delay: (n * 0.47) % 2.8 }
  }),
)

/** 알림의 그림: 박스가 열린 알림은 선물 상자, 나머지는 노래 그림(제목 없이) */
function NoticeArt({ n }: { n: Notice }) {
  if (n.gift || !n.art) {
    return (
      <span className="lock-art gift" aria-hidden="true">
        <Gift size={22} />
      </span>
    )
  }
  return <span className="lock-art" style={songArt(n.art[0], n.art[1])} aria-hidden="true" />
}

function SeasonLights() {
  return (
    <div className="season-lights" aria-hidden="true">
      <svg viewBox="0 0 408 60" preserveAspectRatio="xMidYMin meet">
        <path className="wire" d={WIRE.map(([p0, c, p1], i) => `${i === 0 ? `M${p0[0]} ${p0[1]}` : ''} Q${c[0]} ${c[1]} ${p1[0]} ${p1[1]}`).join(' ')} />
        {BULBS.map((b, i) => (
          <g key={i} transform={`translate(${b.x.toFixed(1)} ${b.y.toFixed(1)}) rotate(${b.deg.toFixed(1)})`}>
            <rect x="-2.6" y="-1" width="5.2" height="4.6" rx="1" fill="#59626d" />
            <ellipse className="bulb" cx="0" cy="10" rx="4.4" ry="6.4" fill={b.color} style={{ color: b.color, animationDelay: `${b.delay.toFixed(2)}s` }} />
          </g>
        ))}
      </svg>
    </div>
  )
}

export default function Home() {
  const { session } = useSession()
  useLandingBeacon()
  const clock = useClock()
  // 크리스마스(11월~이브)·새해(12월 25~31일) 판. 날짜가 지나면 원래 랜딩으로 돌아간다(season.ts).
  const [sl] = useState(() => {
    const s = season(previewNow())
    return s ? seasonLanding(s) : null
  })
  // 로그인하지 않았으면 로그인 뒤 바로 박스 만들기로 오게 한다. 시즌 판은 시즌 박스가 골라진 채로 연다.
  const create = sl ? `/me/boxes/new?preset=${sl.key}` : '/me/boxes/new'
  const target = session?.me ? create : `/login?next=${encodeURIComponent(create)}`
  const notices = sl?.notices ?? NOTICES
  const ctaIcon = sl ? <Gift size={18} /> : <Plus size={18} />
  const ctaLabel = sl?.cta ?? '내 뮤직박스 만들기'
  return (
    <div className="wrap stack-lg">
      {/* 첫 화면: 내 잠금화면. 밤하늘이 배경화면이고 친구들이 보낸 노래가 알림으로 쌓인다. 시즌 판은 박스가 열리는 순간이다. */}
      <section className={`lock-screen${sl ? ` season season-${sl.key}` : ''}`} aria-label={sl ? `${sl.whenLong}에 박스가 열리는 알림 예시` : '잠금화면에 쌓이는 편지 알림 예시'}>
        {sl && <div className="season-snow" aria-hidden="true" />}
        {sl?.lights && <SeasonLights />}
        <div className="lock-time" aria-hidden="true">
          <span className="h">{sl ? KST_TIME.format(sl.opensAt) : TIME.format(clock)}</span>
          <span className="d">{sl ? KST_DATE.format(sl.opensAt) : DATE.format(clock)}</span>
        </div>
        <div className="lock-wall" aria-hidden="true">
          <Emblem />
        </div>
        <ol className="lock-stack">
          {notices.map((n, i) => (
            <li key={n.song} className={`lock-noti depth-${notices.length - 1 - i}`} style={{ animationDelay: `${0.15 + i * 0.25}s` }}>
              <NoticeArt n={n} />
              <span className="lock-body">
                <span className="lock-app">
                  <AppIcon size={14} />
                  Music Letter
                  {i === notices.length - 1 && <span className="noti-tag">예시</span>}
                </span>
                <span className="lock-song">{n.song}</span>
                <span className="lock-from">{n.from}</span>
              </span>
              <span className="lock-when">{n.when}</span>
            </li>
          ))}
        </ol>
      </section>

      <section className="hero" style={{ paddingTop: 0 }}>
        {sl ? (
          <h1>
            친구들이 고른 노래가
            <br />
            <em>{sl.when}</em>에 열려요
          </h1>
        ) : (
          <h1>
            친구들이 보낸 노래가
            <br />
            <em>밤마다</em> 도착해요
          </h1>
        )}
        <p className="lead">
          {sl
            ? '지금 만들어 링크를 걸어 두면, 그날까지는 몇 통 왔는지만 보여요. 친구는 가입 없이 익명으로 한 곡을 보내요.'
            : '로그인 한 번, 제목 한 줄이면 내 뮤직박스가 생겨요. 친구는 가입 없이 익명으로 한 곡을 보내요.'}
        </p>
        <Link id="home-cta" className="btn btn-primary btn-lg cta" to={target}>
          {ctaIcon}
          {ctaLabel}
        </Link>
        <p className="quiet" style={{ marginTop: 14 }}>
          <ShieldCheck size={14} />
          누가 보냈는지 묻지 않아요. 노래와 마음만 전해요.
        </p>
      </section>

      {/* 알림을 열면: 받은 노래가 타일로 쌓인 수신함 */}
      <section className="stack" aria-labelledby="wall-h">
        <div>
          <h2 id="wall-h" className="sec-h">열어 보면 플레이리스트가 돼요</h2>
          <p className="muted" style={{ marginTop: 6 }}>마음에 드는 편지는 공개하고, 카드로 저장해 스토리에 올려요.</p>
        </div>
        <div className="wall" aria-label="수신함 예시">
          <span className="lock-tag wall-tag">예시</span>
          {(sl?.tiles ?? TILES).map((t) => (
            <figure key={t.title} className="wall-tile">
              <SongArt title={t.title} artist={t.artist}>
                <Stamp />
              </SongArt>
              <figcaption>
                <span className="tile-title">{t.title}</span>
                <span className="tile-from">
                  from. <b>{t.from}</b>
                </span>
              </figcaption>
            </figure>
          ))}
        </div>
      </section>

      {/* 하루의 기록: 만들기부터 첫 편지까지(시즌 판은 오늘 만들고 그날 여는 흐름) */}
      <section className="stack" aria-labelledby="day-h">
        <h2 id="day-h" className="sec-h">{sl?.dayTitle ?? '저녁에 만들고, 밤에 받았어요'}</h2>
        <ol className="day">
          {(sl?.day ?? DAY).map((d) => (
            <li key={d.what}>
              <time>{d.at}</time>
              <div>
                <b>{d.what}</b>
                {d.arrived && (
                  <div className="lock-noti day-noti" aria-hidden="true">
                    <NoticeArt n={d.arrived} />
                    <span className="lock-body">
                      <span className="lock-app">
                        <AppIcon size={14} />
                        Music Letter
                      </span>
                      <span className="lock-song">{d.arrived.song}</span>
                      <span className="lock-from">{sl ? d.arrived.from : '익명이 보냈어요'}</span>
                    </span>
                    <span className="lock-when">지금</span>
                  </div>
                )}
                <span className="how">{d.how}</span>
              </div>
            </li>
          ))}
        </ol>
        <p className="faint small">{sl ? '편지 수는 예시예요. 여는 날은 만들 때 바꿀 수 있어요.' : '시각은 예시예요. 편지는 아무 때나 와요.'}</p>
      </section>

      <section className="close">
        <p className="pitch">제목 한 줄이면 돼요.</p>
        <Link className="btn btn-primary btn-lg cta" to={target}>
          {ctaIcon}
          {ctaLabel}
        </Link>
      </section>

      <StickyCta targetId="home-cta" to={target}>
        {ctaIcon}
        {ctaLabel}
      </StickyCta>
    </div>
  )
}
