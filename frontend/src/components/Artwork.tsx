import { Music2 } from 'lucide-react'

/** 민트색 봉투에서 살짝 꺼낸 레코드. 박스 머리와 첫 화면의 상징 그림. 장식이라 스크린 리더에는 숨긴다. */
export function Emblem() {
  return (
    <svg viewBox="0 0 220 156" aria-hidden="true" focusable="false">
      <ellipse cx="110" cy="142" rx="69" ry="5" fill="#0d1115" opacity=".4" />
      <g transform="rotate(11 139 69)">
        <circle cx="139" cy="66" r="55" fill="#1f252c" stroke="#5f7a72" strokeWidth="1" />
        {[48, 43, 38, 33].map((r) => (
          <circle key={r} cx="139" cy="66" r={r} fill="none" stroke="#4a5c57" strokeWidth=".6" opacity=".7" />
        ))}
        <path d="M106 30a49 49 0 0 1 42-12M169 105a49 49 0 0 1-37 10" fill="none" stroke="#a4c7b8" strokeWidth="2" opacity=".25" />
        <circle cx="139" cy="66" r="21" fill="#4ecca3" />
        <path d="M133 60v12m0-11 13-3v11m-13-8 13-3" stroke="#14322a" strokeWidth="2" fill="none" strokeLinecap="round" />
        <ellipse cx="130" cy="72" rx="3.6" ry="2.5" fill="#14322a" />
        <ellipse cx="143" cy="69" rx="3.6" ry="2.5" fill="#14322a" />
      </g>
      <g transform="rotate(-8 97 104)">
        <path d="M33 69 96 31 158 69v61H33Z" fill="#3c8a70" stroke="#8fd1b8" strokeWidth="1" />
        <rect x="43" y="52" width="106" height="70" rx="3" fill="#e4ebe6" />
        <path d="M59 67h41m-41 7h63m-63 7h49" stroke="#6f8f80" strokeWidth="1" opacity=".55" />
        <path d="M33 69 96 106 158 69v61a5 5 0 0 1-5 5H38a5 5 0 0 1-5-5Z" fill="#5fb393" stroke="#9fdcc4" strokeWidth="1" />
        <path d="m34 130 47-40m76 40-47-40" stroke="#3f8c71" strokeWidth="1" opacity=".7" fill="none" />
        <path d="m34 131 61-42 62 42" fill="#7fc7ab" />
        <circle cx="96" cy="108" r="10" fill="#1f4a3c" />
        <path d="M96 112c-2-2-6-4-6-7a3 3 0 0 1 6-1 3 3 0 0 1 6 1c0 3-4 5-6 7Z" fill="#b5e6d1" />
      </g>
    </svg>
  )
}

/** 작은 우표. 타일과 카드의 모서리에 붙인다. */
export function Stamp() {
  return (
    <span className="stamp" aria-hidden="true">
      <Music2 strokeWidth={1.6} />
    </span>
  )
}

const STARS = Array.from({ length: 46 }, (_, i) => {
  // 자리와 크기를 고정해 두어 그릴 때마다 같다.
  const x = (i * 137.5) % 1200
  const y = ((i * 89.3) % 260) + 10
  const r = 0.7 + ((i * 7) % 5) * 0.28
  return { x, y, r, twinkle: i % 2 === 0 }
})

/** 밤하늘: 위쪽에 별 몇 개와 달빛. 장식이라 스크린 리더에는 숨긴다. */
export function Sky() {
  return (
    <div className="sky" aria-hidden="true">
      <span className="moon" />
      <svg viewBox="0 0 1200 280">
        {STARS.map((s, i) => (
          <circle key={i} className={s.twinkle ? 'twinkle' : undefined} cx={s.x} cy={s.y} r={s.r} fill="#eeeeee" opacity={s.twinkle ? 0.6 : 0.35} />
        ))}
      </svg>
    </div>
  )
}
