// 시즌 박스: 크리스마스 0시(11월~12월 24일), 그 뒤로는 1월 1일 0시(12월 25일~31일).
// 여는 날은 한국 시각(KST)으로 정해 서버의 Times.parseInput 과 맞춘다. 그 밖의 달에는 시즌 박스가 없다.

export type SeasonKey = 'xmas' | 'newyear'

export type Season = {
  key: SeasonKey
  /** 만들기 화면의 한 번 누르기 단추 */
  button: string
  /** 제목 칸이 비어 있으면 넣어 줄 제목 */
  title: string
  /** datetime-local 값(KST 벽시계) */
  until: string
  /** 여는 날 설명 한 줄 */
  help: string
  /** 보낸 사람 완료 화면의 권유 */
  invite: string
}

const KST = 9 * 3600_000
// 서버가 받는 가장 이른 여는 시각(지금부터 1시간 뒤)에 여유를 둔다.
const MIN_LEAD = 65 * 60_000

function kstMidnight(y: number, monthIndex: number, day: number) {
  return Date.UTC(y, monthIndex, day) - KST
}

export function season(now = Date.now()): Season | null {
  const k = new Date(now + KST)
  const y = k.getUTCFullYear()
  const m = k.getUTCMonth() + 1
  if (m === 11 || m === 12) {
    if (kstMidnight(y, 11, 25) - now > MIN_LEAD) {
      return {
        key: 'xmas',
        button: '크리스마스 0시에 열기',
        title: '크리스마스에 듣고 싶은 노래',
        until: `${y}-12-25T00:00`,
        help: '12월 25일 0시에 한꺼번에 열려요. 그때까지는 몇 통 왔는지만 보여요.',
        invite: '나도 크리스마스에 열리는 뮤직박스 만들기',
      }
    }
    if (m === 12) {
      return {
        key: 'newyear',
        button: '1월 1일 0시에 열기',
        title: '새해 첫날 듣고 싶은 노래',
        until: `${y + 1}-01-01T00:00`,
        help: '1월 1일 0시에 한꺼번에 열려요. 그때까지는 몇 통 왔는지만 보여요.',
        invite: '나도 새해 첫날 열리는 뮤직박스 만들기',
      }
    }
  }
  return null
}
