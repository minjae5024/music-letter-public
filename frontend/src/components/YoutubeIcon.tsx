/**
 * YouTube 공식 아이콘(빨간 둥근 사각형과 흰 재생 삼각형). 모양·색·비율은 그대로 두고 높이만 정한다(YouTube 브랜드 가이드라인).
 * 유튜브 데이터(썸네일·제목·플레이어)를 보여 주는 곳의 출처 표시로 쓰고, 되도록 YouTube 로 가는 링크 안에 넣는다.
 * title 을 주면 그림으로 읽히고(출처 표시만 할 때), 없으면 옆 글자가 링크 이름이 되도록 스크린리더에서 숨긴다.
 */
export function YoutubeIcon({ height = 17, title }: { height?: number; title?: string }) {
  const width = Math.round((height * 24) / 17)
  return (
    <svg
      className="yt-icon"
      width={width}
      height={height}
      viewBox="0 3.5 24 17"
      role={title ? 'img' : undefined}
      aria-label={title}
      aria-hidden={title ? undefined : true}
      focusable="false"
    >
      <path
        fill="#FF0000"
        d="M23.498 6.186a3.016 3.016 0 0 0-2.122-2.136C19.505 3.545 12 3.545 12 3.545s-7.505 0-9.377.505A3.017 3.017 0 0 0 .502 6.186C0 8.07 0 12 0 12s0 3.93.502 5.814a3.016 3.016 0 0 0 2.122 2.136c1.871.505 9.376.505 9.376.505s7.505 0 9.377-.505a3.015 3.015 0 0 0 2.122-2.136C24 15.93 24 12 24 12s0-3.93-.502-5.814z"
      />
      <path fill="#FFFFFF" d="M9.545 15.568V8.432L15.818 12l-6.273 3.568z" />
    </svg>
  )
}

export const YOUTUBE_TERMS_URL = 'https://www.youtube.com/t/terms'
export const GOOGLE_PRIVACY_URL = 'https://policies.google.com/privacy'

/** 유튜브 데이터를 쓰는 곳 가까이 두는 약관·방침 안내(YouTube API 서비스 약관 III.A). */
export function YoutubeTerms({ lead }: { lead: string }) {
  return (
    <>
      {lead}{' '}
      <a href={YOUTUBE_TERMS_URL} target="_blank" rel="noopener">
        YouTube 서비스 약관
      </a>
      {' · '}
      <a href={GOOGLE_PRIVACY_URL} target="_blank" rel="noopener">
        Google 개인정보처리방침
      </a>
    </>
  )
}
