// 앱 안의 브라우저(카카오톡·인스타그램·라인 등) 판별과 기본 브라우저로 넘기는 주소.
// Google 은 임베디드 웹뷰의 OAuth 를 403 disallowed_useragent 로 막는다. 카카오·네이버 웹 로그인은 앱 안에서도 된다.

export type InAppName = 'kakao' | 'line' | 'instagram' | 'threads' | 'facebook' | 'naver' | 'daum' | 'webview'
export type InApp = { name: InAppName; android: boolean; ios: boolean }

const RULES: [InAppName, RegExp][] = [
  ['kakao', /KAKAOTALK/i],
  ['line', /Line\//i],
  ['instagram', /Instagram/i],
  ['threads', /Barcelona/i], // 스레드 앱
  ['facebook', /FBAN|FBAV/i],
  ['naver', /NAVER\(inapp/i],
  ['daum', /DaumApps/i],
]

export function detectInApp(ua: string = typeof navigator === 'undefined' ? '' : navigator.userAgent): InApp | null {
  const android = /Android/i.test(ua)
  const ios = /iPhone|iPad|iPod/i.test(ua)
  const hit = RULES.find(([, re]) => re.test(ua))
  if (hit) return { name: hit[0], android, ios }
  // 그 밖의 안드로이드 웹뷰는 UA 에 "; wv)" 가 붙는다.
  if (android && /; wv\)/.test(ua)) return { name: 'webview', android, ios }
  return null
}

/** 기본 브라우저로 여는 주소. 없으면(iOS 의 인스타그램 등) 메뉴의 "외부 브라우저로 열기"를 안내한다. */
export function externalUrl(app: InApp, target: string): string | null {
  const url = new URL(target, window.location.origin)
  // kakaotalk:// 는 휴대폰 앱의 주소다. PC 카카오톡에서는 안내와 주소 복사로 둔다.
  if (app.name === 'kakao') return app.android || app.ios ? `kakaotalk://web/openExternal?url=${encodeURIComponent(url.href)}` : null
  if (app.name === 'line') {
    url.searchParams.set('openExternalBrowser', '1')
    return url.href
  }
  if (app.android) {
    const scheme = url.protocol.replace(':', '')
    return `intent://${url.host}${url.pathname}${url.search}#Intent;scheme=${scheme};end`
  }
  return null
}

/** 카카오톡·라인은 앱이 주소를 받아 기본 브라우저를 바로 연다. 같은 탭에서는 한 번만 넘긴다. */
export function opensExternallyByItself(app: InApp) {
  return app.name === 'kakao' || app.name === 'line'
}

const ESCAPED_KEY = 'ml-inapp-escaped'

export function escapedOnce(): boolean {
  try {
    if (sessionStorage.getItem(ESCAPED_KEY)) return true
    sessionStorage.setItem(ESCAPED_KEY, '1')
    return false
  } catch {
    return false
  }
}
