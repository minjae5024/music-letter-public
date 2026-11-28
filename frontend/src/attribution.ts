// 처음 들어온 링크의 유입 경로(utm_source·utm_campaign·utm_content). 이 탭에만 두고
// 첫 화면·박스 방문·가입·박스 만들기 지표에 붙인다. 사람을 가리키는 값이 아니고,
// 서버는 회원·박스와 잇지 않고 단계별 횟수만 센다(EventRecorder.recordSource).

export type Utm = { utmSource?: string; utmCampaign?: string; utmContent?: string }

const KEY = 'ml.utm'
const VALUE = /^[a-z0-9_.-]{1,40}$/

let current: Utm | null = null

function clean(v: string | null) {
  if (!v) return undefined
  const s = v.trim().toLowerCase()
  return VALUE.test(s) ? s : undefined
}

/** 주소의 utm_* 를 읽어 이 탭에 저장한다. 이미 저장된 값이 있으면 그대로 둔다(처음 들어온 경로를 센다). */
export function captureUtm(search: string) {
  const p = new URLSearchParams(search)
  const u: Utm = { utmSource: clean(p.get('utm_source')), utmCampaign: clean(p.get('utm_campaign')), utmContent: clean(p.get('utm_content')) }
  if (!u.utmSource && !u.utmCampaign && !u.utmContent) return
  if (currentUtm().utmSource || currentUtm().utmCampaign || currentUtm().utmContent) return
  current = u
  try {
    sessionStorage.setItem(KEY, JSON.stringify(u))
  } catch {
    // 저장소를 못 쓰는 브라우저는 이번 화면에서만 쓴다
  }
}

export function currentUtm(): Utm {
  if (current) return current
  try {
    const s = sessionStorage.getItem(KEY)
    if (s) current = JSON.parse(s) as Utm
  } catch {
    current = null
  }
  return current ?? {}
}

/** 쿼리·비콘에 붙이는 꼴(utm_source=…). */
export function utmParams(): Record<string, string> {
  const u = currentUtm()
  const q: Record<string, string> = {}
  if (u.utmSource) q.utm_source = u.utmSource
  if (u.utmCampaign) q.utm_campaign = u.utmCampaign
  if (u.utmContent) q.utm_content = u.utmContent
  return q
}
