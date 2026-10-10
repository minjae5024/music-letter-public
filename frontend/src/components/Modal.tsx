import { useEffect, useRef, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { X } from 'lucide-react'

type Props = {
  open: boolean
  onClose: () => void
  label: string
  wide?: boolean
  children: ReactNode
}

// 열린 모달마다 방문 기록을 한 칸 넣어, 뒤로 가기(안드로이드 뒤로 버튼 포함)가 화면 대신 모달을 닫게 한다.
// 알림 링크로 앱 안에서 연 수신함은 기록이 한 칸뿐이라, 이것이 없으면 뒤로 가기에 앱 브라우저가 닫힌다.
// 기록의 키는 이 페이지 로드에서만 쓰므로 새로고침 전에 남은 기록과 섞이지 않는다.
const PAGE = Math.random().toString(36).slice(2, 8)
let seq = 0
const stack: string[] = [] // 기록을 넣은 모달 키(먼저 연 것부터)
const closers = new Map<string, () => void>()
const releasing = new Set<string>()
let flushScheduled = false
let listening = false
// 뒤 화면 스크롤 잠금은 열린 모달 수로 센다. 겹친 모달이 한꺼번에 닫힐 때 각자 이전 값을 되돌리면 잠금이 남는다.
let scrollLocks = 0
let bodyOverflow = ''

function lockScroll() {
  if (scrollLocks++ === 0) {
    bodyOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
  }
}

function unlockScroll() {
  if (scrollLocks > 0 && --scrollLocks === 0) document.body.style.overflow = bodyOverflow
}

function currentKey(): unknown {
  return (window.history.state as { mlModal?: unknown } | null)?.mlModal
}

/** 이 페이지 로드에서 넣은 순번. 모달 기록이 아니거나 새로고침 전의 기록이면 0. */
function seqOf(key: unknown): number {
  if (typeof key !== 'string' || !key.startsWith(`${PAGE}:`)) return 0
  return Number(key.slice(PAGE.length + 1)) || 0
}

/** 뒤로 가기: 지금 기록보다 위에 있던 모달을 위에서부터 닫는다(이미 닫힌 모달의 빈 칸으로 와도 그 위만 닫는다). */
function onPopState() {
  const at = seqOf(currentKey())
  const keep = stack.filter((k) => seqOf(k) <= at).length
  if (keep >= stack.length) return
  const closed = stack.splice(keep).reverse()
  for (const k of closed) closers.get(k)?.()
}

function pushEntry(key: string) {
  if (!listening) {
    window.addEventListener('popstate', onPopState)
    listening = true
  }
  stack.push(key)
  const state = (window.history.state as Record<string, unknown> | null) ?? {}
  window.history.pushState({ ...state, mlModal: key }, '')
}

/**
 * X·배경·Esc 나 화면 쪽 처리로 닫힌 모달의 기록을 걷어 낸다. 같은 순간에 닫힌 모달(편지 모달과 그 위의 신고 모달)은
 * 한 번에 되돌린다. 모달 안에서 다른 화면으로 이동했으면(지금 기록이 모달 것이 아니면) 기록은 그대로 둔다.
 */
function releaseEntry(key: string) {
  if (!stack.includes(key)) return
  releasing.add(key)
  if (flushScheduled) return
  flushScheduled = true
  queueMicrotask(() => {
    flushScheduled = false
    const keys = [...releasing].filter((k) => stack.includes(k))
    releasing.clear()
    if (keys.length === 0) return
    const from = Math.min(...keys.map((k) => stack.indexOf(k)))
    const top = stack.length
    const ours = currentKey() === stack[top - 1]
    // 같은 순간에 새로 연 모달이 위에 있으면 기록을 되돌리지 않는다. 닫힌 모달의 기록은 빈 칸으로 남고,
    // 그 칸으로 돌아오면 onPopState 가 위의 모달을 닫는다.
    if (stack.slice(from).some((k) => !keys.includes(k))) {
      for (const k of keys) stack.splice(stack.indexOf(k), 1)
      return
    }
    stack.splice(from)
    if (ours) window.history.go(-(top - from))
  })
}

/**
 * 화면 한가운데 뜨는 모달. 배경·Esc·X·뒤로 가기로 닫히고, 열려 있는 동안 뒤 화면은 스크롤되지 않는다.
 * 열면 첫 버튼에 포커스를 주고, 닫으면 열기 전 요소로 돌려준다.
 */
export default function Modal({ open, onClose, label, wide, children }: Props) {
  const keyRef = useRef('')
  const sectionRef = useRef<HTMLElement>(null)
  const onCloseRef = useRef(onClose)
  onCloseRef.current = onClose

  useEffect(() => {
    if (!open) return
    let key = keyRef.current
    if (key && releasing.has(key)) {
      releasing.delete(key) // 개발 모드(StrictMode)의 재실행: 넣어 둔 기록을 그대로 쓴다.
    } else {
      key = `${PAGE}:${++seq}`
      keyRef.current = key
      pushEntry(key)
    }
    closers.set(key, () => onCloseRef.current())

    const returnTo = document.activeElement instanceof HTMLElement ? document.activeElement : null
    sectionRef.current?.querySelector<HTMLElement>('button')?.focus({ preventScroll: true })

    const onKey = (e: KeyboardEvent) => {
      // 겹친 모달은 맨 위 것만 닫는다.
      if (e.key === 'Escape' && (stack.length === 0 || stack[stack.length - 1] === key)) onCloseRef.current()
    }
    document.addEventListener('keydown', onKey)
    lockScroll()
    return () => {
      document.removeEventListener('keydown', onKey)
      unlockScroll()
      closers.delete(key)
      releaseEntry(key)
      if (returnTo && returnTo.isConnected) returnTo.focus({ preventScroll: true })
    }
  }, [open])

  if (!open) return null
  return createPortal(
    <div className="modal-backdrop" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <section ref={sectionRef} className={`modal${wide ? ' wide' : ''}`} role="dialog" aria-modal="true" aria-label={label}>
        <button type="button" className="modal-x" aria-label="닫기" onClick={onClose}>
          <X size={20} />
        </button>
        {children}
      </section>
    </div>,
    document.body,
  )
}
