// 로그인 뒤 돌아갈 곳(next). 같은 출처의 경로만 받는다.
// 소셜 로그인은 서버를 거쳐 /me 로 돌아오므로, 버튼을 누를 때 sessionStorage 에 두었다가 /me 에 도착하면 꺼낸다.

const KEY = 'ml-login-next'
const TTL_MS = 10 * 60 * 1000

export function safeNext(value: string | null | undefined): string | null {
  if (!value || !value.startsWith('/') || value.startsWith('//')) return null
  try {
    const url = new URL(value, window.location.origin)
    if (url.origin !== window.location.origin || url.pathname.startsWith('/login')) return null
    return url.pathname + url.search + url.hash
  } catch {
    return null
  }
}

export function rememberNext(next: string | null) {
  try {
    if (next) sessionStorage.setItem(KEY, JSON.stringify({ next, at: Date.now() }))
    else sessionStorage.removeItem(KEY)
  } catch {
    // 저장소를 못 쓰면 /me 로 간다.
  }
}

/** 한 번 꺼내면 지운다. 10분이 지난 값은 버린다. */
export function takeNext(): string | null {
  try {
    const raw = sessionStorage.getItem(KEY)
    if (!raw) return null
    sessionStorage.removeItem(KEY)
    const v = JSON.parse(raw) as { next?: string; at?: number }
    if (typeof v.at !== 'number' || Date.now() - v.at > TTL_MS) return null
    return safeNext(v.next)
  } catch {
    return null
  }
}
