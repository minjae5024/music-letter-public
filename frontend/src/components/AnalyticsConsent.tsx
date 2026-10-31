import { useEffect, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { useSession } from './Session'
import { analyticsAllowedHere, onConsentOpen, readConsent, writeConsent, type Consent } from '../analytics'

/**
 * 방문 통계(Google Analytics) 동의 안내. 측정 ID 가 설정된 배포에서, 이 브라우저가 아직 고르지 않았을 때 화면 아래에 뜬다.
 * 국외 이전 동의에 알려야 하는 항목(받는 자·국가·항목·시기와 방법·목적과 보유 기간·거부 방법과 불이익)을 펼쳐 보이게 하고,
 * 동의와 거부를 같은 크기로 둔다. 고른 뒤에는 바닥글의 "방문 통계 설정"으로 다시 열어 바꿀 수 있다.
 */
export default function AnalyticsConsent() {
  const { session } = useSession()
  const location = useLocation()
  const gaId = session?.site.gaId ?? null
  const version = session?.site.privacyVersion ?? ''
  const [open, setOpen] = useState(false)
  const [current, setCurrent] = useState<Consent | null>(null)

  useEffect(() => {
    if (!gaId || !version) return
    const c = readConsent(version)
    setCurrent(c)
    setOpen(c === null)
    return onConsentOpen(() => {
      setCurrent(readConsent(version))
      setOpen(true)
    })
  }, [gaId, version])

  if (!gaId || !version || !open || !analyticsAllowedHere(location.pathname)) return null

  function choose(c: Consent) {
    writeConsent(version, c)
    setCurrent(c)
    setOpen(false)
  }

  return (
    <section className="consent-bar" role="region" aria-label="방문 통계 동의">
      <div className="consent-inner">
        <p className="consent-title">방문 통계에 동의하시겠어요?</p>
        <p className="small muted">
          어떤 화면이 많이 쓰이는지 알아 서비스를 고치려고 Google Analytics 로 방문 기록을 모아요. 동의하지 않아도 모든 기능을 똑같이 쓸 수 있어요.
          {current && <> 지금은 {current === 'granted' ? '동의한' : '동의하지 않은'} 상태예요.</>}
        </p>
        <details className="consent-more">
          <summary>국외 이전 안내</summary>
          <ul>
            <li>받는 곳: Google LLC(미국), googlekrsupport@google.com</li>
            <li>보내는 항목: 쿠키 ID, 본 화면 주소(박스·편지를 가리키는 값은 지움), 브라우저·기기 정보, IP 주소(대략적 위치를 정하는 데만 쓰고 Google 이 저장하지 않음)</li>
            <li>보내는 때와 방법: 동의한 뒤 화면을 열 때마다 인터넷으로 보내요.</li>
            <li>목적과 보관 기간: 이용 통계. Google 에서 2개월 보관한 뒤 지워요.</li>
            <li>거부: 동의하지 않아도 불이익이 없어요. 동의한 뒤에도 화면 아래 '방문 통계 설정'에서 언제든 철회할 수 있고, 철회하면 이 브라우저의 통계 쿠키를 지워요.</li>
          </ul>
          <Link to="/p/privacy">개인정보처리방침</Link>
        </details>
        <div className="consent-actions">
          <button type="button" className="btn btn-sm btn-outline" onClick={() => choose('denied')}>
            동의하지 않음
          </button>
          <button type="button" className="btn btn-sm btn-outline" onClick={() => choose('granted')}>
            동의
          </button>
        </div>
      </div>
    </section>
  )
}
