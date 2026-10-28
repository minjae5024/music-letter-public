import { useCallback, useEffect, useState } from 'react'
import { api, ApiError } from '../api'
import type { NotificationSettings, Notice } from '../types'
import { Back, Spinner } from '../components/Ui'
import { useToast } from '../components/Toast'

export default function Notifications() {
  const { toast } = useToast()
  const [data, setData] = useState<NotificationSettings | null>(null)
  const [channel, setChannel] = useState<NotificationSettings['channel']>('NONE')
  const [email, setEmail] = useState('')
  const [busy, setBusy] = useState(false)

  const load = useCallback(
    () =>
      api<NotificationSettings>('/api/me/settings/notifications')
        .then((d) => {
          setData(d)
          setChannel(d.channel)
          setEmail(d.email ?? '')
        })
        .catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err')),
    [toast],
  )
  useEffect(() => {
    void load()
  }, [load])

  if (!data) return <div className="wrap"><Spinner /></div>

  async function post(path: string, body?: unknown) {
    setBusy(true)
    try {
      const r = await api<Notice>(path, { method: 'POST', body })
      toast(r.notice)
      await load()
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '처리하지 못했어요.', 'err')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="wrap stack-lg">
      <Back to="/me">내 뮤직박스</Back>
      <div>
        <h1 style={{ marginTop: 4 }}>알림 설정</h1>
      </div>
      {data.notifyIssue && <div className="notice warn">카카오 알림 연결이 끊겨서 알림 방법을 바꿨어요.</div>}

      <form
        className="card stack"
        onSubmit={(e) => {
          e.preventDefault()
          void post('/api/me/settings/notifications', { channel })
        }}
      >
        <h2>받는 방법</h2>
        <p className="small muted">새 편지 알림은 박스마다 모아 보내요. 알림이 너무 많으면 '받지 않음'으로 바로 끌 수 있어요.</p>
        <label className="check">
          <input type="radio" name="channel" checked={channel === 'NONE'} onChange={() => setChannel('NONE')} />
          <span>받지 않음</span>
        </label>
        {data.emailAvailable && (
          <label className="check">
            <input type="radio" name="channel" checked={channel === 'EMAIL'} disabled={!data.emailVerified} onChange={() => setChannel('EMAIL')} />
            <span>
              이메일<span className="sub">{data.emailVerified ? data.email : '아래에서 이메일 인증을 먼저 해 주세요.'}</span>
            </span>
          </label>
        )}
        {data.kakaoAvailable && (
          <label className="check">
            <input type="radio" name="channel" checked={channel === 'KAKAO'} disabled={!data.kakaoLinked} onChange={() => setChannel('KAKAO')} />
            <span>
              카카오톡 나에게 보내기<span className="sub">{data.kakaoLinked ? '연결됨' : '아래에서 카카오를 먼저 연결해 주세요.'}</span>
            </span>
          </label>
        )}
        {!data.emailAvailable && !data.kakaoAvailable && <p className="small muted">지금은 알림을 보낼 수 없어요.</p>}
        <div>
          <button className="btn btn-primary" type="submit" disabled={busy}>
            저장
          </button>
        </div>
      </form>

      {/* 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 인증 폼은 숨기고, 저장된 주소는 지울 수 있게 남긴다(처리방침의 '지울 수 있다' 약속). */}
      {(data.emailAvailable || data.email) && (
        <section className="card stack">
          <h2>알림 받을 이메일</h2>
          {!data.emailAvailable && data.email && <div className="notice warn">지금은 이메일 알림을 보낼 수 없어요. 등록한 이메일로는 알림이 가지 않아요.</div>}
          {data.email && (
            <div className="row-wrap">
              <p className="small muted">
                {data.emailVerified ? '인증된 주소' : '인증 전 주소'}: <span style={{ color: 'var(--text)' }}>{data.email}</span>
              </p>
              <button
                type="button"
                className="btn btn-xs btn-ghost"
                disabled={busy}
                onClick={() => {
                  if (window.confirm('알림 받을 이메일을 지울까요? 이메일 알림도 꺼져요.')) void post('/api/me/settings/email/remove')
                }}
              >
                이메일 지우기
              </button>
            </div>
          )}
          {data.emailAvailable && (
            <form
              className="search-row"
              onSubmit={(e) => {
                e.preventDefault()
                void post('/api/me/settings/email', { email })
              }}
            >
              <input className="input" type="email" required autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="me@example.com" />
              <button className="btn" type="submit" disabled={busy}>
                인증 메일 받기
              </button>
            </form>
          )}
          <p className="tiny muted">이메일 주소는 알림을 보내는 데만 쓰고, 지우거나 탈퇴하면 함께 지워요. 등록하지 않아도 서비스를 쓸 수 있어요.</p>
        </section>
      )}

      {data.kakaoAvailable && (
        <section className="card stack">
          <h2>카카오톡 나에게 보내기</h2>
          <p className="small muted">카카오톡 '나와의 채팅'으로 알림이 와요.</p>
          <p className="tiny muted">카카오 회원번호와 메시지 전송 토큰(암호화 저장)을 알림에만 쓰고, 연결을 끊거나 탈퇴하면 지워요. 연결하지 않아도 서비스를 쓸 수 있어요.</p>
          {data.kakaoFake && <p className="tiny muted">로컬 개발 모드라 실제 카카오 대신 가짜 연결을 써요.</p>}
          <div className="row-wrap">
            <a className="btn" href="/me/settings/kakao/link">
              {data.kakaoLinked ? '다시 연결' : '카카오 연결하기'}
            </a>
            {data.kakaoLinked && (
              <button
                type="button"
                className="btn btn-ghost"
                disabled={busy}
                onClick={() => {
                  if (window.confirm('카카오 알림 연결을 끊을까요?')) void post('/api/me/settings/kakao/unlink')
                }}
              >
                연결 끊기
              </button>
            )}
          </div>
        </section>
      )}
    </div>
  )
}
