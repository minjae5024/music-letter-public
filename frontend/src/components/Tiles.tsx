import { Music2 } from 'lucide-react'
import type { Tile } from '../types'
import { Stamp } from './Artwork'
import { YoutubeIcon } from './YoutubeIcon'

type Props = { tiles: Tile[]; owner?: boolean; onOpen: (tile: Tile) => void }

/** 편지 타일 격자. 타일에는 노래 그림·제목·가수·보낸 사람만 두고, 나머지는 모달에서 보여 준다. */
export function TileGrid({ tiles, owner, onOpen }: Props) {
  return (
    <div className="grid">
      {tiles.map((t) => (
        <TileCard key={t.publicId} tile={t} owner={owner} onOpen={onOpen} />
      ))}
    </div>
  )
}

export function TileArt({ tile, children }: { tile: Tile; children?: React.ReactNode }) {
  return (
    <span className={`tile-art${tile.thumb ? '' : ` ${tile.tone}`}`}>
      {tile.thumb ? (
        <img src={tile.thumb} alt="" loading="lazy" />
      ) : (
        <>
          <span className="initial">{tile.initial}</span>
          <Music2 className="note" size={16} />
        </>
      )}
      {children}
    </span>
  )
}

export function TileCard({ tile, owner, onOpen }: { tile: Tile; owner?: boolean; onOpen: (tile: Tile) => void }) {
  if (tile.status === 'ADMIN_BLOCKED') {
    return (
      <div className="tile blocked">
        <span className="tile-art">
          <span className="small muted">가려짐</span>
        </span>
        <span className="tile-title">운영 정책으로 가려진 편지예요</span>
        <span className="tile-from">{tile.meta}</span>
      </div>
    )
  }
  return (
    <button type="button" className={`tile${tile.unread ? ' unread' : ''}`} onClick={() => onOpen(tile)}>
      <TileArt tile={tile}>
        {owner && tile.unread && <span className="dot" role="img" aria-label="새 편지" />}
        {owner && tile.status === 'PUBLISHED' && <span className="mark">공개</span>}
        {owner && tile.underReview && <span className="mark">검토 중</span>}
        <Stamp />
      </TileArt>
      <span className="tile-title">{tile.title}</span>
      {/* 유튜브 썸네일·제목을 보여 주는 타일에는 출처로 YouTube 아이콘을 둔다(직접 적은 노래에는 없다). */}
      {(tile.artist || tile.thumb) && (
        <span className="tile-sub">
          {tile.thumb && <YoutubeIcon height={13} title="YouTube" />}
          {tile.artist}
        </span>
      )}
      <span className="tile-from">
        from. <b>{tile.from}</b>
        {tile.nicknamed && <span className="tag">(별명)</span>}
      </span>
    </button>
  )
}
