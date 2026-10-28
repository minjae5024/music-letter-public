import { useEffect, useState } from 'react'
import { Flag } from 'lucide-react'
import type { Reason } from '../types'
import Modal from './Modal'
import { useSession } from './Session'

type Props = {
  open: boolean
  onClose: () => void
  reasons: Reason[]
  /** 공개 화면(로그인한 회원만 연다)이면 결과를 알림용 이메일로 알린다고 안내한다(메일이 꺼져 있으면 생략). 수신함이면 보낸 사람 차단 선택지를 둔다. */
  mode: 'public' | 'owner'
  canBlock?: boolean
  busy?: boolean
  onSubmit: (v: { reason: string; detail: string; alsoBlock: boolean }) => void
  onBlockOnly?: () => void
}

export default function ReportModal({ open, onClose, reasons, mode, canBlock, busy, onSubmit, onBlockOnly }: Props) {
  const { session } = useSession()
  // 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 결과 메일을 약속하지 않는다. 제출 뒤 문구는 서버가 준다.
  const mailOff = session?.site.mailMode === 'disabled'
  const [reason, setReason] = useState(reasons[0]?.name ?? 'OTHER')
  const [detail, setDetail] = useState('')
  const [alsoBlock, setAlsoBlock] = useState(false)
  useEffect(() => {
    if (open) {
      setReason(reasons[0]?.name ?? 'OTHER')
      setDetail('')
      setAlsoBlock(false)
    }
  }, [open, reasons])

  return (
    <Modal open={open} onClose={onClose} label="신고하기">
      <form
        className="stack"
        onSubmit={(e) => {
          e.preventDefault()
          onSubmit({ reason, detail, alsoBlock })
        }}
      >
        <div>
          <span className="modal-icon">
            <Flag size={20} />
          </span>
          <h2>신고하기</h2>
          <p className="lead">
            {mode === 'public'
              ? '24시간 안에 확인해요. 개인정보·성적인 내용이거나 여러 명이 신고한 편지는 확인할 때까지 공개 목록에서 내려요.'
              : '신고한 편지는 바로 숨겨지고, 24시간 안에 확인해요.'}
          </p>
        </div>
        <label className="field">
          <span className="label">사유</span>
          <select className="select" value={reason} onChange={(e) => setReason(e.target.value)}>
            {reasons.map((r) => (
              <option key={r.name} value={r.name}>
                {r.label}
              </option>
            ))}
          </select>
        </label>
        <label className="field">
          <span className="label">
            내용<span className="opt">선택</span>
          </span>
          <textarea className="textarea" maxLength={500} rows={3} value={detail} onChange={(e) => setDetail(e.target.value)} />
        </label>
        {mode === 'public' && !mailOff && <p className="small muted">처리 결과는 알림용 이메일을 인증해 두셨다면 그 주소로 알려 드려요.</p>}
        {mode === 'owner' && canBlock && (
          <label className="check">
            <input type="checkbox" checked={alsoBlock} onChange={(e) => setAlsoBlock(e.target.checked)} />
            <span>
              보낸 사람도 차단<span className="sub">보낸 사람이 같은 브라우저에서 보내는 편지는 더 받지 않고, 이미 받은 편지도 숨겨요.</span>
            </span>
          </label>
        )}
        <div className="modal-actions">
          <button type="button" className="btn btn-ghost" onClick={onClose}>
            취소
          </button>
          <button type="submit" className="btn btn-danger" disabled={busy}>
            신고
          </button>
        </div>
        {mode === 'owner' && canBlock && onBlockOnly && (
          <div className="modal-foot">
            <button
              type="button"
              className="btn btn-xs btn-ghost"
              disabled={busy}
              onClick={() => {
                if (window.confirm('신고하지 않고 차단만 할까요? 보낸 사람이 같은 브라우저에서 보내는 편지는 더 받지 않아요.')) onBlockOnly()
              }}
            >
              차단만 하기
            </button>
          </div>
        )}
      </form>
    </Modal>
  )
}
