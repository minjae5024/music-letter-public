import { useEffect, useState } from 'react'
import { beacon, COPY_FAILED, copyText } from '../api'
import Modal from './Modal'
import { useToast } from './Toast'

type Format = 'story' | 'og'

type Props = {
  open: boolean
  onClose: () => void
  title: string
  lead: string
  /** 카드 주소의 앞부분: /me/letters/{id} 또는 /me/boxes/{id} */
  base: string
  /** 저장할 때 함께 복사하는 박스 링크(스토리 링크 스티커용) */
  shareUrl: string
  box: string
  kind: 'letter' | 'box'
  /** 박스를 막 만들었을 때: 스토리 카드만 보이고, 스토리에 올리는 순서와 링크 복사를 함께 보인다. */
  guide?: boolean
}

const FORMATS: { value: Format; label: string; ratio: string; path: string }[] = [
  { value: 'story', label: '스토리', ratio: '9:16', path: 'story.png' },
  { value: 'og', label: '가로', ratio: '2:1', path: 'card.png' },
]

/** 휴대폰처럼 손가락으로 누르는 기기. 내려받기 링크는 데스크톱에서만 쓴다. */
function touchDevice() {
  try {
    return window.matchMedia('(pointer: coarse)').matches
  } catch {
    return false
  }
}

/**
 * 카드 저장. 미리보기를 보여 주고, 휴대폰은 PNG 를 받아 두었다가 공유 시트(이미지 저장·인스타그램)를 연다.
 * 공유 시트가 없으면(일부 앱 안 브라우저) 이미지를 길게 눌러 저장하도록 안내한다.
 * iOS 는 첨부 파일 내려받기를 사진 앱이 아니라 '파일' 앱에 넣어서 스토리에 올릴 수 없다.
 */
export default function CardSaveModal({ open, onClose, title, lead, base, shareUrl, box, kind, guide = false }: Props) {
  const { toast } = useToast()
  const [format, setFormat] = useState<Format>('story')
  const [file, setFile] = useState<File | null>(null)
  const [loadFailed, setLoadFailed] = useState(false)
  const [hint, setHint] = useState(false)
  const touch = touchDevice()
  const current = FORMATS.find((f) => f.value === format)!
  const src = `${base}/${current.path}`

  // 닫을 때 처음 모양으로 돌려 둔다. 열 때 돌리면 지난번 모양의 카드를 한 번 더 받는다.
  useEffect(() => {
    if (!open) {
      setFormat('story')
      setHint(false)
    }
  }, [open])

  // 공유 시트는 누른 순간에 바로 열어야 하므로(iOS) 파일을 미리 받아 둔다.
  useEffect(() => {
    setFile(null)
    setLoadFailed(false)
    if (!open || !touch) return
    const ctrl = new AbortController()
    fetch(src, { credentials: 'same-origin', signal: ctrl.signal })
      .then((res) => {
        if (!res.ok) throw new Error(String(res.status))
        return res.blob()
      })
      .then((blob) => setFile(new File([blob], `music-letter${kind === 'box' ? '-box' : ''}-${format}.png`, { type: 'image/png' })))
      .catch(() => {
        if (!ctrl.signal.aborted) setLoadFailed(true)
      })
    return () => ctrl.abort()
  }, [open, touch, src, kind, format])

  const canShareFile = file !== null && typeof navigator.canShare === 'function' && navigator.canShare({ files: [file] })
  const showHint = touch && (hint || (file !== null && !canShareFile))

  function track() {
    beacon({ type: 'CARD_SAVED', box, kind, format })
  }

  /** 박스 링크를 함께 복사한다. 공유 시트보다 먼저 불러 같은 누름 안에서 처리한다. */
  function copyLink() {
    return copyText(shareUrl).then(
      () => true,
      () => false,
    )
  }

  function share() {
    if (!file) return
    const copied = copyLink()
    navigator.share({ files: [file] }).then(
      async () => {
        track()
        toast((await copied) ? '박스 링크도 복사했어요. 스토리 링크 스티커에 붙여 넣어 주세요.' : '카드를 저장했어요.')
      },
      (e: unknown) => {
        if ((e as { name?: string } | null)?.name !== 'AbortError') setHint(true)
      },
    )
  }

  return (
    <Modal open={open} onClose={onClose} label={title}>
      <div className="stack">
        <div>
          <h2>{title}</h2>
          <p className="lead">{lead}</p>
        </div>
        {!guide && (
        <div className="card-choices compact" role="radiogroup" aria-label="카드 모양">
          {FORMATS.map((f) => (
            <button
              key={f.value}
              type="button"
              role="radio"
              aria-checked={f.value === format}
              className={`card-choice${f.value === format ? ' on' : ''}`}
              onClick={() => {
                setFormat(f.value)
                setHint(false)
              }}
            >
              <span className={`shape shape-${f.value}`} aria-hidden="true" />
              <b>{f.label}</b>
              <span className="small muted">{f.ratio}</span>
            </button>
          ))}
        </div>
        )}
        <img key={src} className={`card-preview ${format}`} src={src} alt={`${current.label} 카드 미리보기`} />
        {loadFailed ? (
          <p className="notice err" role="alert">
            카드를 불러오지 못했어요. 잠시 뒤에 다시 시도해 주세요.
          </p>
        ) : !touch ? (
          <a
            className="btn btn-primary btn-block"
            href={`${src}?download=true`}
            download
            onClick={() => {
              track()
              void copyLink().then((ok) => ok && toast('박스 링크도 복사했어요.'))
            }}
          >
            내려받기
          </a>
        ) : showHint ? (
          <div className="stack">
            <p className="notice">이미지를 길게 눌러 사진에 저장해 주세요.</p>
            <button
              type="button"
              className="btn btn-block"
              onClick={() => void copyLink().then((ok) => toast(ok ? '박스 링크를 복사했어요.' : COPY_FAILED, ok ? 'ok' : 'err'))}
            >
              박스 링크 복사
            </button>
          </div>
        ) : (
          <button type="button" className="btn btn-primary btn-block" disabled={!file} onClick={share}>
            {file ? '저장하기' : '준비 중…'}
          </button>
        )}
        {guide && (
          <div className="story-steps">
            <p className="label">스토리에 올리는 법</p>
            <ol>
              <li>위 카드를 사진에 저장해요.</li>
              <li>인스타그램 스토리에 그 사진을 올리고, 스티커에서 '링크'를 골라요.</li>
              <li>박스 링크를 붙여 넣어요. 친구들이 스티커를 눌러 노래를 보내요.</li>
            </ol>
            <button
              type="button"
              className="btn btn-block"
              onClick={() =>
                void copyLink().then((ok) => {
                  if (ok) beacon({ type: 'BOX_SHARED', box, kind: 'copy' })
                  toast(ok ? '박스 링크를 복사했어요.' : COPY_FAILED, ok ? 'ok' : 'err')
                })
              }
            >
              박스 링크 복사
            </button>
          </div>
        )}
      </div>
    </Modal>
  )
}
