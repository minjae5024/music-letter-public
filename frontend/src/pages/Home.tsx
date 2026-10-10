import { Link } from 'react-router-dom'
import { Link as LinkIcon, Mail, Music2, Plus, ShieldCheck } from 'lucide-react'
import { Emblem, Stamp } from '../components/Artwork'
import { useSession } from '../components/Session'

export default function Home() {
  const { session } = useSession()
  // 로그인하지 않았으면 로그인 뒤 바로 박스 만들기로 오게 한다.
  const target = session?.me ? '/me/boxes/new' : `/login?next=${encodeURIComponent('/me/boxes/new')}`
  return (
    <div className="wrap stack-lg">
      <section className="hero">
        <div className="emblem">
          <Emblem />
        </div>
        <span className="kicker-ko">누군가의 취향이, 나에게 닿는 곳</span>
        <h1 style={{ marginTop: 10 }}>
          익명으로 <em>노래 한 곡</em>을<br />
          받는 뮤직박스
        </h1>
        <p className="lead">링크를 프로필에 걸어 두면, 링크를 연 사람이 노래 한 곡과 짧은 편지를 보내요. 누가 보냈는지는 나도 몰라요.</p>
        <Link className="btn btn-primary btn-lg cta" to={target}>
          <Plus size={18} />
          뮤직박스 만들기
        </Link>
      </section>

      <section className="steps">
        <div className="step">
          <span className="ico">
            <Music2 size={18} />
          </span>
          <div>
            <h3>뮤직박스 만들기</h3>
            <p>제목 한 줄이면 돼요. 정한 날에 한꺼번에 여는 봉인도 걸 수 있어요.</p>
          </div>
        </div>
        <div className="step">
          <span className="ico">
            <LinkIcon size={18} />
          </span>
          <div>
            <h3>링크 걸기</h3>
            <p>인스타·스레드 프로필이나 스토리 링크 스티커에 붙여요.</p>
          </div>
        </div>
        <div className="step">
          <span className="ico">
            <Mail size={18} />
          </span>
          <div>
            <h3>노래 받기</h3>
            <p>마음에 드는 편지는 공개해서 플레이리스트로 만들고, 카드로 저장해요.</p>
          </div>
        </div>
      </section>

      <section className="card preview-card">
        <Stamp />
        <span className="kicker">A little letter for you</span>
        <h2 style={{ marginTop: 8 }}>밤편지</h2>
        <p className="muted">아이유</p>
        <blockquote className="quote" style={{ marginTop: 14 }}>
          말로는 잘 못하겠어서 노래로 보낼게. 오늘 하루 끝에 좋은 꿈이 있길.
        </blockquote>
        <p className="from" style={{ marginTop: 10 }}>
          from. <b>익명</b>
        </p>
      </section>

      <p className="quiet">
        <ShieldCheck size={14} />
        누가 보냈는지 묻지 않아요. 노래와 마음만 전해요.
      </p>
    </div>
  )
}
