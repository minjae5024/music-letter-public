import { useEffect, useId, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { ChevronDown } from 'lucide-react'
import { useSession } from './Session'
import { analyticsAllowedHere, onConsentOpen, readConsent, writeConsent, type Consent } from '../analytics'

/**
 * 방문 통계(Google Analytics) 동의 띠. 국내 사이트처럼 화면 맨 아래 한 줄 띠로 두고, 측정 ID 가 설정된 배포에서
 * 이 브라우저가 아직 고르지 않았을 때만 뜬다. 동의하기 전에는 GA 를 불러오지 않는다(analytics.ts).
 * 국외 이전 동의에 알려야 하는 항목(받는 곳·국가·항목·시기와 방법·목적과 보관 기간·거부와 불이익)은 "자세히 보기"에서 펼치고,
 * 동의와 거부는 같은 모양·크기다. 고른 뒤에는 바닥글의 "방문 통계 설정"으로 다시 열어 바꿀 수 있다.
 */
export default function AnalyticsConsent() {
  const { session } = useSession()
  const location = useLocation()
  const gaId = session?.site.gaId ?? null
  const version = session?.site.privacyVersion ?? ''
  const [open, setOpen] = useState(false)
  const [more, setMore] = useState(false)
  const [current, setCurrent] = useState<Consent | null>(null)
  const moreId = useId()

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
    setMore(false)
  }

  return (
    <section className="consent-bar" role="region" aria-label="방문 통계 동의">
      <div className="consent-inner">
        <div className="consent-main">
          <p className="consent-text">
            서비스 개선을 위해 Google Analytics 로 방문 통계를 모아요. 동의하지 않아도 모든 기능을 쓸 수 있어요.
            {current && <span className="consent-state"> 지금은 {current === 'granted' ? '동의' : '거부'}한 상태예요.</span>}{' '}
            <button type="button" className="consent-toggle" aria-expanded={more} aria-controls={moreId} onClick={() => setMore((m) => !m)}>
              자세히 보기
              <ChevronDown size={14} aria-hidden="true" className={more ? 'is-open' : undefined} />
            </button>
          </p>
          <div className="consent-actions">
            <button type="button" className="btn btn-sm btn-outline" onClick={() => choose('denied')}>
              거부
            </button>
            <button type="button" className="btn btn-sm btn-outline" onClick={() => choose('granted')}>
              동의
            </button>
          </div>
        </div>
        <div id={moreId} className="consent-more" hidden={!more}>
          <p className="consent-more-title">개인정보 국외 이전 안내(선택 동의)</p>
          <ul>
            <li>받는 곳: Google LLC(미국), googlekrsupport@google.com</li>
            <li>보내는 항목: 쿠키 ID, 본 화면 주소(박스·편지를 가리키는 값은 지움), 브라우저·기기 정보, IP 주소(대략적 위치를 정하는 데만 쓰고 Google 이 저장하지 않음)</li>
            <li>보내는 때와 방법: 동의한 뒤 화면을 열 때마다 인터넷으로 보내요.</li>
            <li>목적과 보관 기간: 이용 통계. Google 에서 2개월 보관한 뒤 지워요.</li>
            <li>거부: 동의하지 않아도 불이익이 없어요. 동의한 뒤에도 화면 아래 '방문 통계 설정'에서 언제든 철회할 수 있고, 철회하면 이 브라우저의 통계 쿠키를 지워요.</li>
          </ul>
          <Link to="/p/privacy">개인정보처리방침</Link>
        </div>
      </div>
    </section>
  )
}
