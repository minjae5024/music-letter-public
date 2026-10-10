import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api, ApiError } from '../api'
import { Back } from '../components/Ui'

export default function AccountDelete() {
  const [confirm, setConfirm] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      await api('/api/me/account/delete', { method: 'POST', body: { confirm } })
      window.location.assign('/?bye')
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '처리하지 못했어요.')
      setBusy(false)
    }
  }

  return (
    <div className="wrap stack-lg">
      <Back to="/me">내 뮤직박스</Back>
      <form className="stack" onSubmit={submit}>
        <h1>탈퇴</h1>
        <p>계정과 모든 뮤직박스, 받은 편지가 바로 지워지고 되돌릴 수 없어요.</p>
        <p className="small muted">
          신고 기록은 1년, 발신 기록(IP 해시)은 90일 동안 보관한 뒤 지워요. <Link to="/p/privacy">개인정보처리방침</Link>
        </p>
        {error && (
          <div className="notice err" role="alert">
            {error}
          </div>
        )}
        <label className="field">
          <span className="label">확인을 위해 '탈퇴'라고 적어 주세요</span>
          <input className="input" value={confirm} autoComplete="off" required onChange={(e) => setConfirm(e.target.value)} />
        </label>
        <button className="btn btn-danger btn-block" type="submit" disabled={busy}>
          탈퇴하기
        </button>
      </form>
    </div>
  )
}
