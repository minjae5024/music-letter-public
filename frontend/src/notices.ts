// 서버 리다이렉트(이메일 인증·카카오 연결)가 ?notice= / ?error= 로 넘기는 코드와 보여 줄 문구.
// 주소에 적힌 문장을 그대로 띄우지 않으려고 코드만 받는다. 표에 없는 코드는 보여 주지 않는다.
// 서버 쪽 목록은 RedirectController 에 있다.

const NOTICES = new Map<string, string>([
  ['EMAIL_VERIFIED', '이메일 인증을 마쳤어요. 이제 이 주소로 알림을 받아요.'],
  ['KAKAO_LINKED', "카카오톡 '나에게 보내기'로 알림을 받아요."],
])

const ERRORS = new Map<string, string>([
  ['INVALID_TOKEN', '인증 링크가 올바르지 않아요. 인증을 요청한 계정으로 로그인했는지 확인해 주세요.'],
  ['EXPIRED_TOKEN', '인증 링크가 만료됐어요. 다시 요청해 주세요.'],
  ['MAIL_DISABLED', '지금은 이메일 알림을 쓸 수 없어요.'],
  ['KAKAO_DISABLED', '지금은 카카오 알림을 쓸 수 없어요.'],
  ['KAKAO_CANCELLED', '카카오 연결을 취소했어요.'],
  ['KAKAO_EXPIRED', '연결 요청이 만료됐어요. 다시 시도해 주세요.'],
  ['KAKAO_FAILED', '카카오 연결에 실패했어요. 잠시 뒤에 다시 시도해 주세요.'],
  ['KAKAO_SCOPE', '카카오톡 메시지 전송에 동의해야 알림을 받을 수 있어요.'],
  ['FAILED', '처리하지 못했어요. 잠시 뒤에 다시 시도해 주세요.'],
])

export function noticeText(code: string | null): string | null {
  return code ? (NOTICES.get(code) ?? null) : null
}

export function errorText(code: string | null): string | null {
  return code ? (ERRORS.get(code) ?? null) : null
}
