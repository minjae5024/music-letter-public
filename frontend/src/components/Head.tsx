import { useEffect, useRef, useState } from 'react'
import { useLocation } from 'react-router-dom'
import { useSession } from './Session'
import { analyticsAllowedHere, gaPath, gaReferrer, onConsentChange, readConsent } from '../analytics'

declare global {
  interface Window {
    dataLayer?: unknown[]
    gtag?: (...args: unknown[]) => void
  }
}

/**
 * 문서 제목과 GA4 페이지뷰.
 * 서버가 끼운 <title> 은 처음 연 화면까지만 맞으므로, 화면이 바뀌면 본문의 첫 h1 을 따라간다.
 * GA 는 측정 ID 가 설정된 배포에서, 이 브라우저가 방문 통계에 동의한 경우에만 붙는다(analytics.ts, AnalyticsConsent).
 * 관리 화면에서는 붙지 않는다. 페이지뷰는 주소가 바뀔 때 한 번씩, 박스·편지를 가리키는 값을 지운 주소(gaPath)로 보낸다.
 */
export default function Head() {
  const { session } = useSession()
  const location = useLocation()
  const version = session?.site.privacyVersion ?? ''
  const [consent, setConsent] = useState(() => (version ? readConsent(version) : null))
  useEffect(() => {
    setConsent(version ? readConsent(version) : null)
    return onConsentChange(setConsent)
  }, [version])
  const gaId = session?.site.gaId && consent === 'granted' && analyticsAllowedHere(location.pathname) ? session.site.gaId : null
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
    // 광고·구글 신호는 쓰지 않는다. 페이지뷰는 아래에서 정리한 주소로 직접 보낸다(데이터 스트림의 향상된 측정은 끈다: README).
    window.gtag('config', gaId, { send_page_view: false, allow_google_signals: false, allow_ad_personalization_signals: false })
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
        const safe = gaPath(path)
        const referrer = gaReferrer(document.referrer)
        window.gtag('set', { page_location: window.location.origin + safe, page_path: safe, page_title: safe, page_referrer: referrer })
        window.gtag('event', 'page_view', {
          page_path: safe,
          page_location: window.location.origin + safe,
          page_title: safe,
          page_referrer: referrer,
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
