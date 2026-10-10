import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { Bell, LockKeyhole, Music2, Plus } from 'lucide-react'
import { api, ApiError } from '../api'
import type { MyBoxes as MyBoxesData } from '../types'
import { Empty, Spinner } from '../components/Ui'
import { useToast } from '../components/Toast'

export default function MyBoxes() {
  const { toast } = useToast()
  const [data, setData] = useState<MyBoxesData | null>(null)

  const load = () => api<MyBoxesData>('/api/me/boxes').then(setData).catch((e) => toast(e instanceof ApiError ? e.message : '불러오지 못했어요.', 'err'))
  useEffect(() => {
    void load()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  if (!data) return <div className="wrap"><Spinner /></div>
  const full = data.boxes.length >= data.maxBoxes

  return (
    <div className="wrap stack-lg">
      {data.member.notifyIssue && (
        <div className="notice warn">
          <div className="row between">
            <span>
              카카오 알림 연결이 끊겼어요. <Link to="/me/settings/notifications">알림 설정</Link>
            </span>
            <button
              type="button"
              className="btn btn-xs btn-ghost"
              onClick={async () => {
                await api('/api/me/settings/issue/dismiss', { method: 'POST' })
                void load()
              }}
            >
              닫기
            </button>
          </div>
        </div>
      )}

      <section className="row between">
        <div>
          <span className="kicker">My little music space</span>
          <h1 style={{ marginTop: 4 }}>내 뮤직박스</h1>
        </div>
        <Link className={`btn btn-sm btn-primary${full ? ' disabled' : ''}`} to={full ? '#' : '/me/boxes/new'} aria-disabled={full}>
          <Plus size={16} />새 박스
        </Link>
      </section>

      {data.boxes.length === 0 ? (
        <Empty title="아직 뮤직박스가 없어요" text="하나 만들어 프로필에 걸어 보세요.">
          <Link className="btn btn-primary" to="/me/boxes/new">
            첫 뮤직박스 만들기
          </Link>
        </Empty>
      ) : (
        <div className="box-list">
          {data.boxes.map((b) => (
            <Link className="box-item" key={b.id} to={`/me/boxes/${b.id}`}>
              <span className="mini">{b.sealed ? <LockKeyhole size={20} /> : <Music2 size={20} />}</span>
              <span className="grow">
                <span className="name">{b.title}</span>
                {!b.sealed && b.unread > 0 && <span className="new">새 편지 {b.unread}</span>}
                <p className="sub">
                  {b.sealed ? (
                    <>봉인 중 · {b.sealUntilText}에 열려요 · 편지 {b.letterCount}통</>
                  ) : (
                    <>받은 편지 {b.letterCount}통 · 공개 {b.publishedCount}곡</>
                  )}
                </p>
              </span>
            </Link>
          ))}
        </div>
      )}

      <nav className="row-wrap">
        <Link className="btn btn-sm btn-ghost" to="/me/settings/notifications">
          <Bell size={14} />
          알림 설정 · {data.member.notifyChannelLabel}
        </Link>
        <Link className="btn btn-sm btn-ghost" to="/me/account/delete">
          탈퇴
        </Link>
      </nav>
    </div>
  )
}
