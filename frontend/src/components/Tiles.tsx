import type { Tile } from '../types'
import { songArt } from '../songArt'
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

/**
 * 썸네일이 없는 노래의 그림(빛 번짐, songArt.ts). 제목·가수로 정해져 같은 노래는 어디서나 같은 그림이다.
 * 그림 아래쪽에 제목을 얹는다(앨범 표지처럼). 좁은 칸에서는 CSS 가 제목을 숨긴다.
 */
export function SongArt({ title, artist, children }: { title: string; artist?: string | null; children?: React.ReactNode }) {
  return (
    <span className="tile-art song-art" style={songArt(title, artist)}>
      <b className="song-art-title" aria-hidden="true">
        {title}
      </b>
      {children}
    </span>
  )
}

/** 유튜브 썸네일은 손대지 않고 그대로 보인다(정책: 썸네일 변형 금지). 없을 때만 노래 그림을 그린다. */
export function TileArt({ tile, children }: { tile: Tile; children?: React.ReactNode }) {
  if (!tile.thumb) {
    return (
      <SongArt title={tile.title} artist={tile.artist}>
        {children}
      </SongArt>
    )
  }
  return (
    <span className="tile-art">
      <img src={tile.thumb} alt="" loading="lazy" />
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
