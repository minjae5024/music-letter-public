import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { ChevronLeft, LockKeyhole, Mail } from 'lucide-react'
import { Emblem } from './Artwork'

export function Back({ to, children }: { to: string; children: ReactNode }) {
  return (
    <Link className="back" to={to}>
      <ChevronLeft size={16} />
      {children}
    </Link>
  )
}

export function Spinner({ text = '불러오는 중' }: { text?: string }) {
  return (
    <p className="quiet" role="status">
      <Mail size={14} />
      {text}…
    </p>
  )
}

export function Empty({ title, text, children }: { title: string; text?: string; children?: ReactNode }) {
  return (
    <div className="empty">
      <Mail size={30} />
      <h3>{title}</h3>
      {text && <p className="small">{text}</p>}
      {children}
    </div>
  )
}

type ProfileProps = {
  title: string
  description?: string | null
  compact?: boolean
  kicker?: string
  stats?: { label: string; value: number | string }[]
  sealed?: boolean
  actions?: ReactNode
  foot?: string
}

/** 박스 머리. 상징 그림, 작은 머리글, 제목, 소개, 숫자 한 줄. */
export function Profile({ title, description, compact, kicker, stats, sealed, actions, foot }: ProfileProps) {
  return (
    <section className={`profile${compact ? ' compact' : ''}`}>
      <div className="emblem">
        <Emblem />
      </div>
      {kicker && <span className="kicker-ko">{kicker}</span>}
      <h1 style={{ marginTop: kicker ? 8 : 0 }}>{title}</h1>
      {description && <p className="desc">{description}</p>}
      {(stats?.length || sealed) && (
        <div className="stats">
          {stats?.map((s, i) => (
            <span key={s.label} style={{ display: 'contents' }}>
              {i > 0 && <span className="sep" />}
              <span>
                {s.label} <b>{s.value}</b>
              </span>
            </span>
          ))}
          {sealed && (
            <>
              {stats?.length ? <span className="sep" /> : null}
              <span className="sealed-tag">
                <LockKeyhole size={12} />
                열리기 전
              </span>
            </>
          )}
        </div>
      )}
      {actions && <div className="actions">{actions}</div>}
      {foot && <span className="foot">{foot}</span>}
    </section>
  )
}

export function Pager({ page, totalPages, onPage }: { page: number; totalPages: number; onPage: (p: number) => void }) {
  if (totalPages <= 1) return null
  return (
    <div className="pager">
      <button type="button" className="btn btn-sm" disabled={page <= 0} onClick={() => onPage(page - 1)}>
        이전
      </button>
      <span className="small muted">
        {page + 1} / {totalPages}
      </span>
      <button type="button" className="btn btn-sm" disabled={page + 1 >= totalPages} onClick={() => onPage(page + 1)}>
        다음
      </button>
    </div>
  )
}

/**
 * 기준 요소가 화면 위로 지나가면 아래에 붙는 버튼(휴대폰).
 * 바닥글이 화면에 들어오면 숨겨서 약관·처리방침·신고 안내 링크를 가리지 않는다.
 */
export function StickyCta({ targetId, to, children }: { targetId: string; to: string; children: ReactNode }) {
  const [show, setShow] = useState(false)
  useEffect(() => {
    const target = document.getElementById(targetId)
    if (!target || !('IntersectionObserver' in window)) return
    const foot = document.querySelector('.site-foot')
    let passed = false
    let footVisible = false
    const observer = new IntersectionObserver((entries) => {
      for (const e of entries) {
        if (e.target === target) passed = !e.isIntersecting && e.boundingClientRect.top < 0
        else footVisible = e.isIntersecting
      }
      setShow(passed && !footVisible)
    })
    observer.observe(target)
    if (foot) observer.observe(foot)
    return () => observer.disconnect()
  }, [targetId])
  return (
    <Link className={`btn btn-primary btn-lg sticky-cta${show ? ' show' : ''}`} to={to}>
      {children}
    </Link>
  )
}

type SegProps<T extends string> = { value: T; options: { value: T; label: string }[]; onChange: (v: T) => void; label?: string }

/** 라디오 버튼 묶음. 고른 칸만 Tab 에 걸리고 화살표 키로 옮긴다(라디오 그룹의 키보드 규칙). */
export function Seg<T extends string>({ value, options, onChange, label }: SegProps<T>) {
  const refs = useRef<(HTMLButtonElement | null)[]>([])
  function move(from: number, step: number) {
    const to = (from + step + options.length) % options.length
    onChange(options[to].value)
    refs.current[to]?.focus()
  }
  return (
    <div className="seg" role="radiogroup" aria-label={label}>
      {options.map((o, i) => (
        <button
          key={o.value}
          ref={(el) => {
            refs.current[i] = el
          }}
          type="button"
          role="radio"
          aria-checked={o.value === value}
          tabIndex={o.value === value ? 0 : -1}
          className={o.value === value ? 'on' : ''}
          onClick={() => onChange(o.value)}
          onKeyDown={(e) => {
            if (e.key === 'ArrowRight' || e.key === 'ArrowDown') {
              e.preventDefault()
              move(i, 1)
            } else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') {
              e.preventDefault()
              move(i, -1)
            }
          }}
        >
          {o.label}
        </button>
      ))}
    </div>
  )
}

export function count(text: string) {
  return Array.from(text || '').length
}
