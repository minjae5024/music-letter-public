/**
 * 방문 통계(Google Analytics) 동의와 보낼 주소 정리.
 * GA 는 Google LLC(미국)로 국외 이전되고 서비스 제공 계약에 필요한 처리가 아니어서, 이 브라우저에서 동의한 경우에만 불러온다
 * (처리방침 1·5·8절, 개인정보보호법 제28조의8 제1항 제1호). 동의는 처리방침 판(privacyVersion)과 함께 저장해, 방침이 바뀌면 다시 묻는다.
 * 저장소(localStorage)를 쓸 수 없는 브라우저에서는 묻기만 하고 기억하지 못한다(GA 도 불러오지 않는다).
 */

const KEY = 'ml_analytics_consent'
const CHANGE = 'ml-analytics-consent'
const OPEN = 'ml-analytics-consent-open'

export type Consent = 'granted' | 'denied'

export function readConsent(version: string): Consent | null {
  try {
    const raw = window.localStorage.getItem(KEY)
    if (!raw) return null
    const v = JSON.parse(raw) as { v?: string; c?: string }
    if (v.v !== version) return null
    return v.c === 'granted' || v.c === 'denied' ? v.c : null
  } catch {
    return null
  }
}

export function writeConsent(version: string, c: Consent) {
  try {
    window.localStorage.setItem(KEY, JSON.stringify({ v: version, c, at: new Date().toISOString() }))
  } catch {
    // 저장하지 못해도 이번 화면에서는 고른 대로 한다.
  }
  if (c === 'denied') {
    // 이미 불러온 GA 가 있으면 저장을 멈추게 하고 쿠키를 지운다(다음 화면부터는 불러오지 않는다).
    window.gtag?.('consent', 'update', { analytics_storage: 'denied' })
    clearGaCookies()
  }
  window.dispatchEvent(new CustomEvent<Consent>(CHANGE, { detail: c }))
}

export function onConsentChange(fn: (c: Consent) => void) {
  const h = (e: Event) => fn((e as CustomEvent<Consent>).detail)
  window.addEventListener(CHANGE, h)
  return () => window.removeEventListener(CHANGE, h)
}

/** 바닥글의 "방문 통계 설정"이 동의 안내를 다시 연다. */
export function openConsent() {
  window.dispatchEvent(new Event(OPEN))
}

export function onConsentOpen(fn: () => void) {
  window.addEventListener(OPEN, fn)
  return () => window.removeEventListener(OPEN, fn)
}

/** GA 쿠키(_ga, _ga_<ID>)를 지운다. GA 는 상위 도메인에 쿠키를 두므로 도메인 후보마다 지운다. */
export function clearGaCookies() {
  const names = document.cookie
    .split(';')
    .map((c) => c.split('=')[0].trim())
    .filter((n) => n === '_ga' || n.startsWith('_ga_'))
  const parts = window.location.hostname.split('.')
  const domains = [''].concat(parts.map((_, i) => '; domain=.' + parts.slice(i).join('.')).slice(0, Math.max(0, parts.length - 1)))
  for (const n of names) {
    for (const d of domains) document.cookie = `${n}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/${d}`
  }
}

/** 관리 화면(SSH 터널의 localhost)과 관리 주소에서는 GA 를 쓰지 않는다. */
export function analyticsAllowedHere(path: string) {
  const host = window.location.hostname
  return !path.startsWith('/admin') && host !== 'localhost' && host !== '127.0.0.1'
}

/**
 * GA 로 보낼 주소. 박스 주소·편지 ID·알림 해지 토큰·박스 번호처럼 사람이나 편지를 가리키는 값은 지우고, 쿼리와 # 은 보내지 않는다.
 * 화면 제목도 박스 이름(이용자가 적은 글)이 들어가므로 이 주소를 대신 쓴다.
 */
export function gaPath(path: string) {
  return path
    .replace(/^\/b\/[^/]+\/l\/[^/]+/, '/b/:slug/l/:letter')
    .replace(/^\/b\/(?!:slug)[^/]+/, '/b/:slug')
    .replace(/^\/n\/unsubscribe\/[^/]+/, '/n/unsubscribe/:token')
    .replace(/^\/me\/boxes\/(?!new$)[^/]+/, '/me/boxes/:id')
}

/**
 * GA 로 보낼 이전 주소(page_referrer). GA 는 따로 정하지 않으면 document.referrer 를 그대로 보내므로,
 * 이 사이트 안의 주소는 gaPath 로 정리하고 바깥 주소는 도메인만 남긴다(경로·쿼리에 토큰이 있을 수 있다).
 */
export function gaReferrer(ref: string) {
  if (!ref) return ''
  try {
    const u = new URL(ref)
    return u.origin === window.location.origin ? u.origin + gaPath(u.pathname) : u.origin
  } catch {
    return ''
  }
}
