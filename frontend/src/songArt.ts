/**
 * 썸네일이 없는 노래의 그림(빛 번짐). 제목·가수로 색 셋과 자리가 정해지므로 같은 노래는 어디서나 같은 그림이다.
 * 유튜브 썸네일은 바꾸지 않는다(정책: 썸네일 변형 금지). 이 그림은 쓸 수 있는 썸네일이 없을 때만 쓴다.
 * 홍보 제작(홍보/제작/posts-worlds.mjs)도 이 파일을 그대로 불러 쓴다. 그래서 브라우저·React 에 기대지 않는다.
 *
 * 그리는 법: 바탕색 위에 어둡게 한 겹, 색 원 셋을 크게 흐린 빛, 거친 결, 아래쪽 어둠(제목을 읽히게).
 * 흐린 원은 가우스 흐림(σ = 변의 13%)의 모양을 원형 그러데이션 단계로 옮겼다.
 */

type Palette = { bg: string; a: string; b: string }

/** 색 셋 10개. 서비스의 민트(주 버튼)·라일락(봉인)·경고색과 겹치지 않게 골랐다. */
const PALETTES: Palette[] = [
  { bg: '#e4572e', a: '#f3c14b', b: '#20263a' },
  { bg: '#2b50c8', a: '#f6a5c0', b: '#f4ead8' },
  { bg: '#efb52f', a: '#1f4d3e', b: '#e4572e' },
  { bg: '#1f5243', a: '#f1d6a2', b: '#e98a6b' },
  { bg: '#f0a6ae', a: '#7b2337', b: '#fff1e4' },
  { bg: '#252c6b', a: '#f3c14b', b: '#8ec1e6' },
  { bg: '#efe5d0', a: '#20305a', b: '#e4572e' },
  { bg: '#5e3772', a: '#f59d6b', b: '#f4ead8' },
  { bg: '#a9cdb4', a: '#21433a', b: '#f4ead8' },
  { bg: '#7a2433', a: '#ebc35f', b: '#f4ead8' },
]

/** FNV-1a(코드 포인트 단위) */
function hash(s: string): number {
  let h = 0x811c9dc5
  for (const ch of s) {
    h ^= ch.codePointAt(0) ?? 0
    h = Math.imul(h, 0x01000193) >>> 0
  }
  return h >>> 0
}

/** mulberry32: 같은 씨앗이면 같은 수열 */
function rng(seed: number): () => number {
  let a = seed
  return () => {
    a = (a + 0x6d2b79f5) | 0
    let t = Math.imul(a ^ (a >>> 15), 1 | a)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

function rgba(hex: string, alpha: number): string {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16))
  return `rgba(${r},${g},${b},${+alpha.toFixed(3)})`
}

const SIGMA = 13 // 흐림 정도(변의 %)
const BLOB_ALPHA = 0.9
// 흐린 원의 가장자리: 반지름에서 σ 단위로 떨어진 거리와 그 자리의 진하기(정규분포 누적값)
const FALLOFF: [number, number][] = [
  [-2, 0.977],
  [-1, 0.841],
  [0, 0.5],
  [1, 0.159],
  [2, 0.023],
]

function blob(color: string, cx: number, cy: number, rad: number): string {
  const extent = rad + 2.6 * SIGMA
  const at = (d: number) => `${+(((rad + d * SIGMA) / extent) * 100).toFixed(2)}%`
  const stops = FALLOFF.map(([k, v]) => `${rgba(color, BLOB_ALPHA * v)} ${at(k)}`)
  return `radial-gradient(ellipse ${+extent.toFixed(2)}% ${+extent.toFixed(2)}% at ${+cx.toFixed(2)}% ${+cy.toFixed(2)}%, ${stops.join(', ')}, ${rgba(color, 0)} 100%)`
}

/**
 * 거친 결: 흑백 잡음을 겹침(overlay)으로 얹는다. 한 장을 바둑판으로 깐다.
 * 큰따옴표를 쓰지 않아(SVG 속성 따옴표는 %22) HTML style 속성에도 그대로 넣을 수 있다.
 */
const GRAIN_SVG =
  '<svg xmlns="http://www.w3.org/2000/svg" width="140" height="140"><filter id="g">' +
  '<feTurbulence type="fractalNoise" baseFrequency="1.1" numOctaves="2" stitchTiles="stitch"/>' +
  '<feColorMatrix values="0.33 0.33 0.33 0 0 0.33 0.33 0.33 0 0 0.33 0.33 0.33 0 0 0 0 0 0 1"/>' +
  '<feComponentTransfer><feFuncR type="linear" slope="3" intercept="-1"/><feFuncG type="linear" slope="3" intercept="-1"/>' +
  '<feFuncB type="linear" slope="3" intercept="-1"/></feComponentTransfer></filter>' +
  '<rect width="140" height="140" filter="url(#g)" opacity="0.12"/></svg>'
const GRAIN = `url('data:image/svg+xml,${encodeURIComponent(GRAIN_SVG).replace(/'/g, '%27')}')`
/** 아래쪽 어둠: 제목(밝은 글자)이 밝은 색 위에서도 읽히게 */
const SCRIM = 'linear-gradient(180deg, rgba(13,15,18,0) 45%, rgba(13,15,18,0.62))'
const SHADE = 'linear-gradient(rgba(20,22,26,0.38), rgba(20,22,26,0.38))'

export type SongArtStyle = {
  backgroundColor: string
  backgroundImage: string
  backgroundSize: string
  backgroundBlendMode: string
}

const seeded = (title: string, artist?: string | null) => {
  const r = rng(hash(`${title}\u0001${artist ?? ''}`))
  return { r, p: PALETTES[Math.floor(r() * PALETTES.length)] }
}

/** 그 노래 그림의 색 셋(홍보 제작이 장 바탕을 그림 색으로 물들일 때 쓴다) */
export function songPalette(title: string, artist?: string | null): Palette {
  return seeded(title, artist).p
}

/** 노래 그림의 배경 스타일. React 의 style 에 그대로 넣거나 cssText 로 바꿔 쓴다. */
export function songArt(title: string, artist?: string | null): SongArtStyle {
  const { r, p } = seeded(title, artist)
  // 원 셋: 위에 그린 것이 위에 온다(CSS 배경은 앞에 적은 층이 위)
  const blobs = [p.a, p.bg, p.b].map((c) => blob(c, r() * 100, r() * 100, 30 + r() * 22))
  return {
    backgroundColor: p.bg,
    backgroundImage: [SCRIM, GRAIN, ...blobs.reverse(), SHADE].join(', '),
    backgroundSize: ['auto', '140px 140px', 'auto', 'auto', 'auto', 'auto'].join(', '),
    backgroundBlendMode: ['normal', 'overlay', 'normal', 'normal', 'normal', 'normal'].join(', '),
  }
}

/** 같은 그림을 style 속성 글자로(홍보 제작의 HTML 문자열용) */
export function songArtCss(title: string, artist?: string | null): string {
  const s = songArt(title, artist)
  return `background-color:${s.backgroundColor};background-image:${s.backgroundImage};background-size:${s.backgroundSize};background-blend-mode:${s.backgroundBlendMode}`
}
