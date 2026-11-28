/**
 * 서비스 아이콘 A1 "편지 친구": 민트 둥근 네모 위 웃는 크림 봉투와 음표. public/favicon.svg 와 같은 그림이고,
 * 서버가 그리는 편지 카드의 앱 아이콘(CardArt.appIcon)도 같은 모양이다. 글자 옆에 붙는 장식이라 스크린 리더에서 숨긴다.
 */
export function AppIcon({ size = 24, className }: { size?: number; className?: string }) {
  return (
    <svg className={`app-icon${className ? ` ${className}` : ''}`} width={size} height={size} viewBox="0 0 1024 1024" aria-hidden="true" focusable="false">
      <rect width="1024" height="1024" rx="224" fill="#4ECCA3" />
      <g fill="#232931" transform="translate(604 350)">
        <rect x="32" y="-180" width="28" height="190" rx="10" />
        <path d="M60-178C136-154 168-98 140-28C128-80 96-100 60-102Z" />
        <ellipse cx="0" cy="2" rx="62" ry="48" transform="rotate(-22)" />
      </g>
      <rect x="230" y="354" width="600" height="420" rx="56" fill="#232931" />
      <rect x="212" y="332" width="600" height="420" rx="56" fill="#FFF6E6" stroke="#232931" strokeWidth="26" />
      <g fill="none" stroke="#232931" strokeLinecap="round">
        <path d="M240 362L512 556L784 362" strokeWidth="26" strokeLinejoin="round" />
        <path d="M478 668Q512 700 546 668" strokeWidth="18" />
      </g>
      <circle cx="436" cy="622" r="27" fill="#232931" />
      <circle cx="588" cy="622" r="27" fill="#232931" />
      <ellipse cx="380" cy="672" rx="34" ry="20" fill="#F4A6A0" />
      <ellipse cx="644" cy="672" rx="34" ry="20" fill="#F4A6A0" />
    </svg>
  )
}
