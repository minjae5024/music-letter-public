import { useEffect, useRef } from 'react'

type RenderOptions = {
  sitekey: string
  theme?: 'auto' | 'light' | 'dark'
  callback: (token: string) => void
  'error-callback': (code: string) => void
  'expired-callback': () => void
  'timeout-callback': () => void
}

declare global {
  interface Window {
    turnstile?: {
      render: (el: HTMLElement, options: RenderOptions) => string | undefined
      reset: (widgetId?: string) => void
      remove: (widgetId?: string) => void
    }
  }
}

const SCRIPT = 'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit'
/** 앱 안의 브라우저가 스크립트를 막거나 망이 느릴 때 기다리는 시간. */
const LOAD_TIMEOUT_MS = 15000
let loading: Promise<void> | null = null

/** Cloudflare 스크립트는 처음 필요할 때 한 번만 붙인다. 실패하면 다음에 다시 붙여 본다. */
function loadScript(): Promise<void> {
  if (window.turnstile) return Promise.resolve()
  if (loading) return loading
  loading = new Promise<void>((resolve, reject) => {
    const script = document.createElement('script')
    script.src = SCRIPT
    script.async = true
    const fail = () => {
      window.clearTimeout(timer)
      loading = null
      script.remove()
      reject(new Error('turnstile script'))
    }
    const timer = window.setTimeout(fail, LOAD_TIMEOUT_MS)
    script.onload = () => {
      window.clearTimeout(timer)
      if (window.turnstile) resolve()
      else fail()
    }
    script.onerror = fail
    document.head.appendChild(script)
  })
  return loading
}

type Props = {
  siteKey: string
  /** 값이 바뀌면 위젯을 다시 돌려 새 토큰을 받는다(토큰은 한 번만 쓸 수 있다). */
  resetKey: number
  onToken: (token: string) => void
  onExpire: () => void
  /** 스크립트를 불러오지 못했거나 위젯이 오류를 냈다(앱 안의 브라우저에서 생길 수 있다). */
  onFail: () => void
}

/** Cloudflare Turnstile 봇 확인 위젯. 대부분은 누를 것 없이 저절로 끝나고, 필요할 때만 체크 상자를 보인다. */
export default function Turnstile({ siteKey, resetKey, onToken, onExpire, onFail }: Props) {
  const box = useRef<HTMLDivElement>(null)
  const widgetId = useRef<string | undefined>(undefined)
  const handlers = useRef({ onToken, onExpire, onFail })

  useEffect(() => {
    handlers.current = { onToken, onExpire, onFail }
  })

  useEffect(() => {
    let cancelled = false
    loadScript().then(
      () => {
        if (cancelled || !box.current || !window.turnstile) return
        try {
          widgetId.current = window.turnstile.render(box.current, {
            sitekey: siteKey,
            theme: 'auto',
            callback: (token) => handlers.current.onToken(token),
            'error-callback': () => handlers.current.onFail(),
            'expired-callback': () => handlers.current.onExpire(),
            'timeout-callback': () => handlers.current.onExpire(),
          })
        } catch {
          handlers.current.onFail()
        }
      },
      () => {
        if (!cancelled) handlers.current.onFail()
      },
    )
    return () => {
      cancelled = true
      if (widgetId.current) window.turnstile?.remove(widgetId.current)
      widgetId.current = undefined
    }
  }, [siteKey])

  useEffect(() => {
    if (resetKey > 0 && widgetId.current) window.turnstile?.reset(widgetId.current)
  }, [resetKey])

  return <div ref={box} className="turnstile" />
}
