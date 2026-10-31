import { useEffect, useState, type ReactNode } from 'react'
import { Play } from 'lucide-react'
import type { Tile } from '../types'
import Modal from './Modal'
import { YoutubeIcon, YoutubeTerms } from './YoutubeIcon'

/**
 * 유튜브 플레이어(유튜브 정책: 200×200 이상, 오버레이 금지, 백그라운드 재생 금지).
 * 처음에는 썸네일과 재생 단추만 두고, 누르면 youtube-nocookie 임베드를 넣는다.
 */
export function Player({ videoId, thumb, title }: { videoId: string; thumb: string | null; title: string }) {
  const [playing, setPlaying] = useState(false)
  useEffect(() => {
    setPlaying(false)
  }, [videoId])
  return (
    <div>
      <div className="player-frame">
        {playing ? (
          <iframe
            src={`https://www.youtube-nocookie.com/embed/${videoId}?autoplay=1&playsinline=1&rel=0&modestbranding=1`}
            title="YouTube 동영상 플레이어"
            allow="autoplay; encrypted-media; picture-in-picture; fullscreen"
            referrerPolicy="strict-origin-when-cross-origin"
            allowFullScreen
          />
        ) : (
          <button type="button" className="cover" onClick={() => setPlaying(true)} aria-label={`${title} 재생`}>
            {thumb ? <img src={thumb} alt="" /> : null}
            <span className="play">
              <Play size={22} fill="currentColor" />
            </span>
          </button>
        )}
      </div>
      <p className="yt-credit">
        <a className="yt-link" href={`https://www.youtube.com/watch?v=${videoId}`} target="_blank" rel="noopener">
          <YoutubeIcon />
          YouTube에서 보기
        </a>
      </p>
      <p className="yt-credit faint">
        <YoutubeTerms lead="재생은 YouTube가 제공해요." />
      </p>
    </div>
  )
}

type Props = { tile: Tile | null; onClose: () => void; actions?: ReactNode }

/** 편지 한 통의 모달: 노래·가수, 플레이어, 편지, 보낸 사람, 그리고 화면별 버튼. */
export default function LetterModal({ tile, onClose, actions }: Props) {
  return (
    <Modal open={tile !== null} onClose={onClose} label={tile?.title ?? '편지'}>
      {tile && (
        <div className="stack">
          <div>
            <h2>{tile.title}</h2>
            {tile.artist && (
              <p className="muted" style={{ marginTop: 2 }}>
                {tile.artist}
              </p>
            )}
          </div>
          {tile.play && <Player videoId={tile.play} thumb={tile.thumb} title={tile.title} />}
          {tile.note && <p className="small muted">{tile.note}</p>}
          {tile.message && <blockquote className="quote">{tile.message}</blockquote>}
          <p className="from">
            from. <b>{tile.meta}</b>
          </p>
          {actions && <div className="row-wrap">{actions}</div>}
        </div>
      )}
    </Modal>
  )
}
