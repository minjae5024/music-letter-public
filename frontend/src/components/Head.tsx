import { useEffect, useRef } from 'react'
import { useLocation } from 'react-router-dom'
import { useSession } from './Session'

declare global {
  interface Window {
    dataLayer?: unknown[]
    gtag?: (...args: unknown[]) => void
  }
}

/**
 * 문서 제목과 GA4 페이지뷰.
 * 서버가 끼운 <title> 은 처음 연 화면까지만 맞으므로, 화면이 바뀌면 본문의 첫 h1 을 따라간다.
 * GA 는 측정 ID 가 설정된 배포에서만 붙고, 페이지뷰는 주소가 바뀔 때 한 번씩 보낸다.
 */
export default function Head() {
  const { session } = useSession()
  const location = useLocation()
  const gaId = session?.site.gaId ?? null
  const sentFor = useRef<string | null>(null)
  // 처음 연 화면은 서버가 끼운 제목(박스 이름·"공개된 노래" 같은 구분)이 더 정확하므로 그대로 두고,
  // 화면 안에서 이동한 뒤부터 h1 을 따라간다.
  const initialPath = useRef(location.pathname)
  const navigated = initialPath.current !== location.pathname

  useEffect(() => {
    if (!gaId || window.gtag) return
    window.dataLayer = window.dataLayer ?? []
    window.gtag = function gtag() {
      window.dataLayer!.push(arguments)
    } as (...args: unknown[]) => void
    window.gtag('js', new Date())
    window.gtag('config', gaId, { send_page_view: false })
    const script = document.createElement('script')
    script.async = true
    script.src = `https://www.googletagmanager.com/gtag/js?id=${encodeURIComponent(gaId)}`
    document.head.appendChild(script)
  }, [gaId])

  useEffect(() => {
    const main = document.querySelector('main')
    if (!main) return
    const path = location.pathname
    const sync = () => {
      if (navigated) {
        const heading = main.querySelector('h1')?.textContent?.trim()
        if (path === '/') document.title = 'Music Letter'
        else if (heading) document.title = `${heading} · Music Letter`
        else return
      }
      if (gaId && window.gtag && sentFor.current !== path) {
        sentFor.current = path
        window.gtag('event', 'page_view', {
          page_path: path,
          page_location: window.location.href,
          page_title: document.title,
        })
      }
    }
    sync()
    const observer = new MutationObserver(sync)
    observer.observe(main, { childList: true, subtree: true, characterData: true })
    return () => observer.disconnect()
  }, [location.pathname, gaId, navigated])

  return null
}
