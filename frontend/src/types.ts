// 서버 JSON API 와 맞춘 타입. Java 쪽은 kr.musicletter.web.api.dto 에 같은 이름의 record 가 있다.

export type Me = { memberId: number; admin: boolean } | null

export type Session = {
  me: Me
  csrfToken: string
  providers: { id: string; label: string }[]
  site: {
    baseUrl: string
    contactEmail: string | null
    donationUrl: string | null
    gaId: string | null
    devLogin: boolean
    /** 봇 확인(Cloudflare Turnstile) 위젯의 사이트 키. 꺼져 있으면 null. */
    turnstileSiteKey: string | null
    /** 메일이 실제로 나가는지. ML_MAIL_MODE=smtp 일 때만 true. false 면 보내는 사람의 이메일 알림 신청 칸을 숨긴다. */
    mailEnabled: boolean
    /** 메일 모드. disabled 면 화면의 이메일 기능(알림 채널·인증·신고 결과 안내)을 모두 숨긴다. */
    mailMode: 'smtp' | 'log' | 'disabled'
    operatorName: string
    termsVersion: string
    privacyVersion: string
  }
  retention: { senderLogDays: number; deletedLetterDays: number; reportDays: number; eventDays: number }
}

export type Reason = { name: string; label: string }

export type BoxPublic = {
  slug: string
  title: string
  description: string | null
  letterCount: number
  publishedCount: number
  sealed: boolean
  sealUntilText: string | null
  remaining: string | null
  owner: boolean
  ownerBoxId: number | null
  shareUrl: string
}

export type SendPage = {
  box: BoxPublic
  submitKey: string
  searchAvailable: boolean
  unavailableMessage: string
  showSongs: boolean
  paused: boolean
  pausedMessage: string | null
  /** 유튜브 검색·링크 확인에 붙이는 토큰(6시간, 이 박스와 이 브라우저에 묶임) */
  searchToken: string
}

export type SendRequest = {
  submitKey: string
  source: 'TEXT' | 'SEARCH' | 'URL'
  songTitle: string
  songArtist: string
  videoId: string
  videoUrl: string
  message: string
  showNickname: boolean
  nickname: string
  /** 서버가 TURNSTILE_REQUIRED 로 봇 확인을 요구했을 때 위젯이 준 토큰. 평소엔 빈 값. */
  turnstileToken: string
}

export type Sent = {
  slug: string
  letterPublicId: string
  seq: number
  sealed: boolean
  sealUntilText: string | null
  boxTitle: string
  /** 보낸 사람의 "주인이 열면 알림" 신청 토큰. 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) null. */
  notifyToken: string | null
  /** 보내기 화면과 같은 기준(봉인 아님·공개 곡 있음)으로 "공개된 노래 보기"를 보일지. */
  showSongs: boolean
  /** 받은 사람의 공개 화면에 보일 모습(공개 화면용 타일). */
  tile: Tile
}

export type Tile = {
  id: number | null
  publicId: string
  title: string
  artist: string | null
  from: string
  nicknamed: boolean
  meta: string
  thumb: string | null
  tone: string
  initial: string
  play: string | null
  note: string | null
  /** 영상 정보를 30일 규칙으로 지운 편지는 null */
  yt: string | null
  ytLabel: string | null
  message: string | null
  status: 'RECEIVED' | 'PUBLISHED' | 'HIDDEN' | 'ADMIN_BLOCKED'
  unread: boolean
  canBlock: boolean
  pageUrl: string | null
  /** 공개 신고로 공개가 자동 취소되어 운영자가 확인 중(주인만 true). 이동안 다시 공개할 수 없다. */
}

export type SongsPage = { box: BoxPublic; tiles: Tile[]; page: number; totalPages: number; reasons: Reason[] }

export type PublicLetter = { box: BoxPublic; tile: Tile; shareUrl: string; reasons: Reason[] }

export type Notice = { notice: string }

export type MyBoxes = {
  member: { email: string | null; notifyChannelLabel: string; notifyIssue: string | null }
  boxes: {
    id: number
    slug: string
    title: string
    letterCount: number
    publishedCount: number
    sealed: boolean
    unread: number
    sealUntilText: string | null
  }[]
  maxBoxes: number
}

export type Inbox = {
  box: {
    id: number
    slug: string
    title: string
    description: string | null
    letterCount: number
    publishedCount: number
    sealUntilText: string | null
    sealInput: string | null
    remaining: string | null
    paused: boolean
    suspended: boolean
  }
  sealed: boolean
  /** 여는 날이 있던 박스가 열린 지 3일 안(수신함이 카드 저장을 권한다) */
  justOpened: boolean
  tab: 'all' | 'published' | 'hidden'
  tiles: Tile[]
  page: number
  totalPages: number
  counts: { all: number; published: number; hidden: number; unread: number }
  lastArrival: string | null
  shareUrl: string
  notifyIssue: string | null
  reasons: Reason[]
}

export type NotificationSettings = {
  channel: 'NONE' | 'EMAIL' | 'KAKAO'
  email: string | null
  emailVerified: boolean
  /** 이메일 알림을 고를 수 있는지(ML_MAIL_MODE=disabled 면 false). kakaoAvailable 과 대칭. */
  emailAvailable: boolean
  kakaoAvailable: boolean
  kakaoLinked: boolean
  kakaoFake: boolean
  notifyIssue: string | null
}

export type SignupPending = { providerLabel: string; loginEmail: string | null; loginEmailVerified: boolean }

export type SearchItem = {
  videoId: string
  title: string
  channel: string
  thumbnailUrl: string
  duration: string | null
  embeddable: boolean | null
}

// ── 관리 ──

export type AdminDashboard = {
  today: string
  todayCounts: Record<string, number>
  yesterdayCounts: Record<string, number>
  searchUsed: number
  searchLimit: number
  unitsUsed: number
  unitsLimit: number
  searchOff: boolean
  mailUsed: number
  mailLimit: number
  outboxPending: number
  outboxFailed: number
  reportsOpen: number
  members: number
  activeBoxes: number
  letters: number
  kakaoFailing: number
  cardBytes: string
  bannedWordCount: number
  bannedWordSource: string
  signals: Signal[]
  jobs: AdminJob[]
  youtubeMode: string
  kakaoMode: string
  mailMode: string
  tempBlocks: { publicId: string; until: string; expired: boolean }[]
}

export type Signal = { name: string; formula: string; display: string; threshold: string; pass: boolean }

export type AdminJob = { code: string; label: string; lastSuccess: string | null; lastSuccessRel: string | null }

export type AdminReport = {
  id: number
  createdAt: string
  createdRel: string
  reason: string
  reporterType: string
  reporterMemberId: number | null
  /** 2026-10-11 이전 비회원 공개 신고에만 있다. */
  contactEmail: string | null
  letterPublicId: string
  messageSnapshot: string | null
  nicknameSnapshot: string | null
  videoId: string | null
  songSnapshot: string | null
  detail: string | null
  senderHash: string
  senderCount: number
  status: string
  action: string | null
  tempBlockUntil: string | null
  adminNote: string | null
}

export type AdminReports = { open: boolean; reports: AdminReport[]; actions: Reason[] }

export type AdminLetter = {
  id: number
  publicId: string
  status: string
  adminBlockUntil: string | null
  /** 공개 신고로 공개가 자동 취소되어 결정을 기다리는 시각. */
  box: { slug: string; title: string; suspended: boolean; active: boolean } | null
  seqNo: number
  hasVideo: boolean
  videoId: string | null
  videoTitle: string | null
  channelTitle: string | null
  songLine: string | null
  youtubeUrl: string
  message: string | null
  nickname: string | null
  createdAt: string
  senderHash: string
  senderLetters: number
  senderReports: number
  senderBanned: boolean
  ipHash: string
  userAgent: string | null
  reports: { id: number; createdAt: string; reason: string; status: string; action: string | null; adminNote: string | null }[]
  actions: AdminAction[]
}

export type AdminAction = { at: string; adminMemberId: number | null; action: string; letter: string | null; note: string | null }

export type AdminBox = {
  box: {
    id: number
    slug: string
    title: string
    description: string | null
    status: string
    suspended: boolean
    paused: boolean
    memberId: number | null
    letterCount: number
    publishedCount: number
    sealUntil: string | null
    createdAt: string
  }
  letters: {
    id: number
    publicId: string
    seqNo: number
    status: string
    song: string | null
    message: string | null
    nickname: string | null
    senderHash: string
    createdAt: string
  }[]
  page: number
  totalPages: number
  actions: AdminAction[]
}

export type AdminBans = {
  bans: { id: number; senderHash: string; letterPublicId: string | null; note: string | null; createdAt: string; expiresAt: string }[]
}

export type AdminOutbox = {
  status: string
  statuses: string[]
  rows: {
    id: number
    createdAt: string
    channel: string
    type: string
    memberId: number | null
    attempts: number
    nextAttemptAt: string | null
    lastError: string | null
    status: string
  }[]
}

/** 유입 경로 한 줄(MetricsService.SourceRow). 값이 없으면 빈 문자열. */
export type SourceRow = {
  source: string
  campaign: string
  content: string
  landing: number
  box: number
  signup: number
  boxCreated: number
}

export type AdminMetrics = {
  from: string
  to: string
  columns: string[]
  rows: Record<string, string | number | null>[]
  signals: Signal[]
  sources: SourceRow[]
  shares: { link_copied: number; link_shared: number; box_cards_saved: number }
}
