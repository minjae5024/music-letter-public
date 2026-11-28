// 시즌 박스: 크리스마스(11월~12월 24일 저녁), 그 뒤로는 새해(12월 25일~31일).
// 여는 날은 한국 시각(KST)으로 정해 서버의 Times.parseInput 과 맞춘다. 그 밖의 달에는 시즌 박스가 없다.
// 크리스마스는 이브 저녁 8시를 미리 채우고(0시보다 이브 저녁에 열고 싶은 사람이 많을 것이라는 운영자 판단), 시각은
// 만들기 화면에서 바꿀 수 있다. 여는 날이 12월 24일·25일이면 서버가 박스 스토리 카드를 크리스마스 판으로 그린다.

export type SeasonKey = 'xmas' | 'newyear'

export type Season = {
  key: SeasonKey
  /** 만들기 화면의 한 번 누르기 단추 */
  button: string
  /** 제목 칸이 비어 있으면 넣어 줄 제목 */
  title: string
  /** 미리 채울 여는 시각. datetime-local 값(KST 벽시계) */
  until: string
  /** 단추 아래 설명 한 줄 */
  help: string
  /** 보낸 사람 완료 화면의 권유 */
  invite: string
  /** 보낸 사람 완료 화면의 설명 */
  pitch: string
  /** 여는 날이 이 시즌 안인가(datetime-local 값). 단추가 눌린 모습을 정한다 */
  covers: (value: string) => boolean
}

const KST = 9 * 3600_000
// 서버가 받는 가장 이른 여는 시각(지금부터 1시간 뒤)에 여유를 둔다.
const MIN_LEAD = 65 * 60_000

function kstTime(y: number, monthIndex: number, day: number, hour = 0) {
  return Date.UTC(y, monthIndex, day, hour) - KST
}

export function season(now = Date.now()): Season | null {
  const k = new Date(now + KST)
  const y = k.getUTCFullYear()
  const m = k.getUTCMonth() + 1
  if (m === 11 || m === 12) {
    const eve = kstTime(y, 11, 24, 20) - now > MIN_LEAD
    if (eve || kstTime(y, 11, 25) - now > MIN_LEAD) {
      return {
        key: 'xmas',
        button: '크리스마스 박스 만들기',
        title: '크리스마스에 듣고 싶은 노래',
        until: eve ? `${y}-12-24T20:00` : `${y}-12-25T00:00`,
        help: eve
          ? '이브 저녁 8시에 한꺼번에 열려요. 여는 시각은 아래에서 바꿀 수 있어요.'
          : '크리스마스 0시에 한꺼번에 열려요. 여는 시각은 아래에서 바꿀 수 있어요.',
        invite: '나도 크리스마스에 열리는 뮤직박스 만들기',
        pitch: '링크 하나 걸어 두면, 크리스마스에 친구들이 고른 노래가 한꺼번에 열려요.',
        covers: (v) => v.startsWith(`${y}-12-24`) || v.startsWith(`${y}-12-25`),
      }
    }
    if (m === 12 && kstTime(y + 1, 0, 1) - now > MIN_LEAD) {
      return {
        key: 'newyear',
        button: '새해 박스 만들기',
        title: '새해 첫날 듣고 싶은 노래',
        until: `${y + 1}-01-01T00:00`,
        help: '1월 1일 0시에 한꺼번에 열려요. 여는 시각은 아래에서 바꿀 수 있어요.',
        invite: '나도 새해 첫날 열리는 뮤직박스 만들기',
        pitch: '링크 하나 걸어 두면, 새해 첫날 0시에 친구들이 고른 노래가 한꺼번에 열려요.',
        covers: (v) => v.startsWith(`${y + 1}-01-01`),
      }
    }
  }
  return null
}
