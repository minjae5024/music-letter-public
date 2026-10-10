// fetch 를 얇게 감싼다. 바꾸는 요청에는 세션 응답에서 받은 CSRF 토큰을 X-XSRF-TOKEN 헤더로 붙인다.
let csrfToken = ''
let csrfRefresher: (() => Promise<void>) | null = null

export function setCsrfToken(token: string) {
  csrfToken = token
}

/** 세션(CSRF 토큰)을 다시 받는 함수. SessionProvider 가 넣는다. */
export function setCsrfRefresher(fn: (() => Promise<void>) | null) {
  csrfRefresher = fn
}

export class ApiError extends Error {
  status: number
  code: string

  constructor(status: number, code: string, message: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

type Options = { method?: 'GET' | 'POST' | 'DELETE'; body?: unknown }

export async function api<T>(path: string, options: Options = {}, retried = false): Promise<T> {
  const method = options.method ?? 'GET'
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (options.body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') headers['X-XSRF-TOKEN'] = csrfToken
  const res = await fetch(path, {
    method,
    headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
    credentials: 'same-origin',
  })
  if (res.status === 204) return undefined as T
  const text = await res.text()
  let data: Record<string, unknown> | null = null
  try {
    data = text ? (JSON.parse(text) as Record<string, unknown>) : null
  } catch {
    data = null
  }
  if (!res.ok) {
    const code = typeof data?.code === 'string' ? data.code : 'ERROR'
    // CSRF 거부는 코드 없는 403 이다. 세션 요청이 실패해 토큰이 비었거나 토큰이 낡았으면 세션을 다시 받고 한 번만 다시 보낸다.
    const csrfRejected = res.status === 403 && method !== 'GET' && (!csrfToken || typeof data?.code !== 'string')
    if (csrfRejected && !retried && csrfRefresher) {
      const before = csrfToken
      await csrfRefresher().catch(() => {})
      if (csrfToken && csrfToken !== before) return api<T>(path, options, true)
    }
    const message =
      typeof data?.message === 'string'
        ? data.message
        : res.status === 401
          ? '로그인이 필요해요.'
          : csrfRejected
            ? '페이지를 새로고침한 뒤 다시 시도해 주세요.'
            : res.status === 403
              ? '들어갈 수 없는 곳이에요.'
              : '잠시 문제가 생겼어요. 조금 뒤에 다시 시도해 주세요.'
    throw new ApiError(res.status, code, message)
  }
  return data as T
}

export function beacon(params: Record<string, string>) {
  try {
    const body = new URLSearchParams(params)
    if (navigator.sendBeacon) navigator.sendBeacon('/api/events', body)
    else fetch('/api/events', { method: 'POST', body, keepalive: true, credentials: 'same-origin' })
  } catch {
    // 지표 실패는 무시
  }
}

/** 클립보드 API 가 없거나 거부되면(일부 웹뷰) 숨긴 textarea 와 execCommand 로 다시 해 본다. */
export async function copyText(text: string) {
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text)
      return
    } catch {
      // 아래 방법으로 다시 해 본다.
    }
  }
  // iOS 는 readonly 칸에서 select() 만으로 선택되지 않아 setSelectionRange 를 함께 쓴다. 포커스는 원래 요소로 돌려준다.
  const before = document.activeElement instanceof HTMLElement ? document.activeElement : null
  const ta = document.createElement('textarea')
  ta.value = text
  ta.setAttribute('readonly', '')
  ta.style.position = 'fixed'
  ta.style.top = '0'
  ta.style.left = '0'
  ta.style.opacity = '0'
  document.body.appendChild(ta)
  let ok = false
  try {
    ta.focus({ preventScroll: true })
    ta.select()
    ta.setSelectionRange(0, text.length)
    ok = document.execCommand('copy')
  } catch {
    ok = false
  } finally {
    ta.remove()
    before?.focus({ preventScroll: true })
  }
  if (!ok) throw new Error('copy failed')
}

export type ShareResult = 'shared' | 'cancelled' | 'copied' | 'failed'

/** 공유 시트를 열고, 없거나 실패하면 복사한다. 사용자가 닫은 경우(AbortError)만 취소로 본다. */
export async function shareOrCopy(url: string, title: string): Promise<ShareResult> {
  if (navigator.share) {
    try {
      await navigator.share({ title, url })
      return 'shared'
    } catch (e) {
      if ((e as { name?: string } | null)?.name === 'AbortError') return 'cancelled'
    }
  }
  try {
    await copyText(url)
    return 'copied'
  } catch {
    return 'failed'
  }
}

export const COPY_FAILED = '복사하지 못했어요. 주소를 길게 눌러 복사해 주세요.'
