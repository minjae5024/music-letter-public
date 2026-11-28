import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { Music2, Plus, ShieldCheck } from 'lucide-react'
import { Emblem, Stamp } from '../components/Artwork'
import { useSession } from '../components/Session'
import { beacon } from '../api'
import { utmParams } from '../attribution'
import { StickyCta } from '../components/Ui'

/** 잠금화면에 쌓인 알림 예시. 뒤에서 앞 순서. 실제 편지가 아니라 화면이 '예시'로 표시한다(가짜 편지 0). */
const NOTICES = [
  { tone: 'tone-4', initial: '우', song: '우리의 밤은 당신의 낮보다 아름답다 · 코요태', from: '익명이 보냈어요', when: '어제' },
  { tone: 'tone-2', initial: '봄', song: '봄날 · 방탄소년단', from: "'옆자리'가 보냈어요", when: '2시간 전' },
  { tone: 'tone-1', initial: '밤', song: '밤편지 · 아이유', from: '익명이 보냈어요 · 출근길에 들을 노래 3통째', when: '지금' },
]

/** 수신함 예시 타일. 썸네일 없는 직접 적은 노래의 모습(톤 바탕 + 첫 글자). */
const TILES = [
  { tone: 'tone-1', initial: '밤', title: '밤편지', from: '익명' },
  { tone: 'tone-2', initial: '봄', title: '봄날', from: '옆자리' },
  { tone: 'tone-4', initial: '우', title: '우리의 밤은 당신의 낮보다 아름답다', from: '익명' },
  { tone: 'tone-3', initial: '사', title: '사건의 지평선', from: '익명' },
  { tone: 'tone-2', initial: '너', title: '너의 모든 순간', from: '동기' },
  { tone: 'tone-1', initial: 'S', title: 'Supernova', from: '익명' },
]

/** 하루의 기록 예시: 만들기부터 첫 편지까지. 시각은 예시다. 마지막 줄은 첫 화면에서 본 알림 그대로 도착한다. */
const DAY = [
  { at: '20:12', what: '뮤직박스를 만들었어요', how: '로그인 한 번, 제목 한 줄. 원하면 타임캡슐처럼 여는 날도 정해요.' },
  { at: '20:13', what: '프로필에 링크를 걸었어요', how: '인스타·스레드 프로필이나 스토리 링크 스티커에 붙여요.' },
  { at: '23:41', what: '첫 편지가 도착했어요', how: '친구는 가입 없이 노래 제목 하나와 한 줄 편지만 적어요. 누가 보냈는지는 나도 몰라요.', arrived: NOTICES[2] },
]

const TIME = new Intl.DateTimeFormat('ko-KR', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
const DATE = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'long' })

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

export default function Home() {
  const { session } = useSession()
  useLandingBeacon()
  const now = useClock()
  // 로그인하지 않았으면 로그인 뒤 바로 박스 만들기로 오게 한다.
  const target = session?.me ? '/me/boxes/new' : `/login?next=${encodeURIComponent('/me/boxes/new')}`
  return (
    <div className="wrap stack-lg">
      {/* 첫 화면: 내 잠금화면. 밤하늘이 배경화면이고 친구들이 보낸 노래가 알림으로 쌓인다. */}
      <section className="lock-screen" aria-label="잠금화면에 쌓이는 편지 알림 예시">
        <div className="lock-time" aria-hidden="true">
          <span className="h">{TIME.format(now)}</span>
          <span className="d">{DATE.format(now)}</span>
        </div>
        <div className="lock-wall" aria-hidden="true">
          <Emblem />
        </div>
        <ol className="lock-stack">
          {NOTICES.map((n, i) => (
            <li key={n.song} className={`lock-noti depth-${NOTICES.length - 1 - i}`} style={{ animationDelay: `${0.15 + i * 0.25}s` }}>
              <span className={`lock-art ${n.tone}`} aria-hidden="true">
                {n.initial}
              </span>
              <span className="lock-body">
                <span className="lock-app">
                  Music Letter
                  {i === NOTICES.length - 1 && <span className="noti-tag">예시</span>}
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
        <h1>
          친구들이 보낸 노래가<br />
          <em>밤마다</em> 도착해요
        </h1>
        <p className="lead">로그인 한 번, 제목 한 줄이면 내 뮤직박스가 생겨요. 친구는 가입 없이 익명으로 한 곡을 보내요.</p>
        <Link id="home-cta" className="btn btn-primary btn-lg cta" to={target}>
          <Plus size={18} />내 뮤직박스 만들기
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
          {TILES.map((t) => (
            <figure key={t.title} className="wall-tile">
              <span className={`tile-art ${t.tone}`} aria-hidden="true">
                <span className="initial">{t.initial}</span>
                <Music2 className="note" size={14} />
                <Stamp />
              </span>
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

      {/* 하루의 기록: 만들기부터 첫 편지까지 */}
      <section className="stack" aria-labelledby="day-h">
        <h2 id="day-h" className="sec-h">저녁에 만들고, 밤에 받았어요</h2>
        <ol className="day">
          {DAY.map((d) => (
            <li key={d.at}>
              <time>{d.at}</time>
              <div>
                <b>{d.what}</b>
                {d.arrived && (
                  <div className="lock-noti day-noti" aria-hidden="true">
                    <span className={`lock-art ${d.arrived.tone}`}>{d.arrived.initial}</span>
                    <span className="lock-body">
                      <span className="lock-app">Music Letter</span>
                      <span className="lock-song">{d.arrived.song}</span>
                      <span className="lock-from">익명이 보냈어요</span>
                    </span>
                    <span className="lock-when">지금</span>
                  </div>
                )}
                <span className="how">{d.how}</span>
              </div>
            </li>
          ))}
        </ol>
        <p className="faint small">시각은 예시예요. 편지는 아무 때나 와요.</p>
      </section>

      <section className="close">
        <p className="pitch">제목 한 줄이면 돼요.</p>
        <Link className="btn btn-primary btn-lg cta" to={target}>
          <Plus size={18} />내 뮤직박스 만들기
        </Link>
      </section>

      <StickyCta targetId="home-cta" to={target}>
        <Plus size={18} />내 뮤직박스 만들기
      </StickyCta>
    </div>
  )
}
