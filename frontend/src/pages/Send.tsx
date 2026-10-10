import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Link2, LockKeyhole, Mail, Music2, Pencil, Play, Search, Send as SendIcon, User } from 'lucide-react'
import { api, ApiError, beacon } from '../api'
import type { SearchItem, SendPage, SendRequest, Sent } from '../types'
import { Profile, Seg, Spinner, count } from '../components/Ui'
import { useSession } from '../components/Session'
import { useToast } from '../components/Toast'
import Turnstile from '../components/Turnstile'
import { detectInApp, externalUrl } from '../inapp'
import ErrorPage from './ErrorPage'

type Mode = 'text' | 'search' | 'url'
const SONG_MAX = 60
const ARTIST_MAX = 40
const MSG_MAX = 100
/** 확인 버튼 없이 바로 확인할 만한 유튜브 주소(영상 ID 11자까지 들어온 것). */
const YT_URL = /^(https?:\/\/)?((www|m|music)\.)?(youtube\.com\/(watch\?(.*&)?v=|shorts\/|live\/|embed\/)|youtu\.be\/)[\w-]{11}/i

/** 한글 IME 조합을 끝내는 Enter(Safari 는 keyCode 229)는 검색·칸 이동으로 보지 않는다. */
function composing(e: React.KeyboardEvent) {
  return e.nativeEvent.isComposing || e.keyCode === 229
}

function sameTerm(a: string) {
  return a.trim().replace(/\s+/g, ' ').toLowerCase()
}

export default function Send() {
  const { slug = '' } = useParams()
  const navigate = useNavigate()
  const { toast } = useToast()
  const { session } = useSession()
  const siteKey = session?.site.turnstileSiteKey ?? null
  const inApp = useMemo(() => detectInApp(), [])
  const [page, setPage] = useState<SendPage | null>(null)
  const [error, setError] = useState<ApiError | null>(null)

  const [anon, setAnon] = useState<'anon' | 'nick'>('anon')
  const [nickname, setNickname] = useState('')
  const [mode, setMode] = useState<Mode>('text')
  const [songTitle, setSongTitle] = useState('')
  const [songArtist, setSongArtist] = useState('')
  const [message, setMessage] = useState('')
  const [video, setVideo] = useState<SearchItem | null>(null)
  const [preview, setPreview] = useState(false)
  const [q, setQ] = useState('')
  const [results, setResults] = useState<SearchItem[] | null>(null)
  const [searchStatus, setSearchStatus] = useState('')
  const [searchOff, setSearchOff] = useState(false)
  const [searching, setSearching] = useState(false)
  const [url, setUrl] = useState('')
  const [urlStatus, setUrlStatus] = useState('')
  const [busy, setBusy] = useState(false)
  const [formError, setFormError] = useState('')
  // 봇 확인: 서버가 TURNSTILE_REQUIRED 로 요구할 때만 위젯을 보인다.
  const [challenge, setChallenge] = useState(false)
  const [challengeFailed, setChallengeFailed] = useState(false)
  const [resetKey, setResetKey] = useState(0)
  const tokenRef = useRef('') // 아직 쓰지 않은 확인 토큰
  const waitingRef = useRef(false) // 확인이 끝나면 바로 보낼지
  const nicknameRef = useRef<HTMLInputElement>(null)
  const titleRef = useRef<HTMLInputElement>(null)
  const artistRef = useRef<HTMLInputElement>(null)
  const messageRef = useRef<HTMLTextAreaElement>(null)
  const searchingRef = useRef(false)
  const searchedRef = useRef('') // 결과를 받은 마지막 검색어
  const askedRef = useRef('') // 마지막으로 확인을 요청한 링크
  const resolveSeq = useRef(0) // 늦게 온 링크 확인 응답을 버리는 번호
  const urlTimer = useRef<number | undefined>(undefined)

  useEffect(() => () => window.clearTimeout(urlTimer.current), [])

  useEffect(() => {
    api<SendPage>(`/api/boxes/${slug}`)
      .then((p) => {
        setPage(p)
        setSearchOff(!p.searchAvailable)
      })
      .catch((e) => setError(e instanceof ApiError ? e : new ApiError(500, 'ERROR', '')))
  }, [slug])

  if (error) return <ErrorPage status={error.status} message={error.message} />
  if (!page) return <div className="wrap"><Spinner /></div>
  const { box } = page

  const songReady = mode === 'text' ? count(songTitle.trim()) > 0 && count(songTitle) <= SONG_MAX : video !== null
  const ready = songReady && count(message) <= MSG_MAX && count(songArtist) <= ARTIST_MAX && (anon === 'anon' || nickname.trim())

  // 검색 한 번이 하루 쿼터(회당 100유닛)를 쓰므로, 기다리는 중 다시 누르기와 같은 검색어 재요청을 막는다.
  async function search() {
    const term = q.trim()
    if (searchingRef.current) return
    if (term.length < 2) {
      setSearchStatus('두 글자 이상 입력해 주세요.')
      return
    }
    if (results && sameTerm(term) === searchedRef.current) {
      setSearchStatus(results.length ? '' : '검색 결과가 없어요.')
      return
    }
    searchingRef.current = true
    setSearching(true)
    setSearchStatus('찾는 중…')
    try {
      const r = await api<{ status: string; message?: string; items?: SearchItem[] }>(`/api/yt/search?q=${encodeURIComponent(term)}`)
      if (r.status === 'unavailable') {
        setSearchOff(true)
        setSearchStatus(r.message || page!.unavailableMessage)
        return
      }
      searchedRef.current = sameTerm(term)
      setResults(r.items ?? [])
      setSearchStatus(r.items?.length ? '' : '검색 결과가 없어요.')
    } catch (e) {
      setSearchStatus(e instanceof ApiError ? e.message : '검색하지 못했어요.')
    } finally {
      searchingRef.current = false
      setSearching(false)
    }
  }

  async function resolve(value: string) {
    const u = value.trim()
    if (!u) return
    window.clearTimeout(urlTimer.current)
    const seq = ++resolveSeq.current
    askedRef.current = u
    setUrlStatus('확인 중…')
    try {
      const r = await api<{ status: string; item: SearchItem }>('/api/yt/resolve', { method: 'POST', body: { url: u } })
      if (seq !== resolveSeq.current) return // 그사이 링크나 고르는 방법을 바꿨으면 버린다.
      setVideo(r.item)
      setUrlStatus('')
    } catch (e) {
      if (seq !== resolveSeq.current) return
      askedRef.current = ''
      setUrlStatus(e instanceof ApiError ? e.message : '영상을 확인하지 못했어요.')
    }
  }

  /**
   * 링크가 바뀌면 고른 영상을 풀어, 미리 본 영상과 다른 영상이 저장되지 않게 한다. 유튜브 주소 모양이면 바로 확인한다
   * (안드로이드 키보드의 클립보드 칩은 paste 이벤트 없이 값만 바꾼다).
   */
  function changeUrl(value: string, now = false) {
    setUrl(value)
    const u = value.trim()
    window.clearTimeout(urlTimer.current)
    if (u === askedRef.current) return
    resolveSeq.current++
    askedRef.current = ''
    setVideo(null)
    setPreview(false)
    setUrlStatus('')
    if (!YT_URL.test(u)) return
    if (now) void resolve(u)
    else urlTimer.current = window.setTimeout(() => void resolve(u), 400)
  }

  function pick(next: Mode) {
    window.clearTimeout(urlTimer.current)
    resolveSeq.current++
    setMode(next)
    setVideo(null)
    setPreview(false)
    setUrlStatus('')
    askedRef.current = ''
  }

  /** 필터 오류가 어느 칸 때문인지 알 수 있으면 그 칸을 가리킨다. 문구에 칸 이름이 없으면 내용이 있는 칸이 하나일 때만. */
  function fieldFor(err: ApiError): HTMLElement | null {
    if (!err.code.startsWith('FILTER_')) return null
    const named: [string, HTMLElement | null][] = [
      ['노래 제목', titleRef.current],
      ['가수', artistRef.current],
      ['별명', nicknameRef.current],
      ['메시지', messageRef.current],
    ]
    const hit = named.find(([word]) => err.message.includes(word))
    if (hit) return hit[1]
    const filled: (HTMLElement | null)[] = []
    if (message.trim()) filled.push(messageRef.current)
    if (anon === 'nick' && nickname.trim()) filled.push(nicknameRef.current)
    if (err.code === 'FILTER_REPEAT' && mode === 'text') {
      if (songTitle.trim()) filled.push(titleRef.current)
      if (songArtist.trim()) filled.push(artistRef.current)
    }
    return filled.length === 1 ? filled[0] : null
  }

  function submit(e: React.FormEvent) {
    e.preventDefault()
    if (!ready || busy) return
    void send()
  }

  /** 확인 위젯이 토큰을 주면, 보내려다 확인을 요구받은 상태일 때 바로 다시 보낸다. 제출 키는 그대로라 두 번 저장되지 않는다. */
  function gotToken(token: string) {
    tokenRef.current = token
    setChallengeFailed(false)
    if (waitingRef.current && ready && !busy) void send()
  }

  async function send() {
    // 확인 토큰은 한 번만 쓸 수 있어 보낼 때 비운다.
    const turnstileToken = tokenRef.current
    tokenRef.current = ''
    waitingRef.current = false
    setBusy(true)
    setFormError('')
    // 링크로 고른 영상도 확인된 videoId 만 보낸다. 서버가 링크를 다시 풀면 미리 본 영상과 달라질 수 있다.
    const body: SendRequest = {
      submitKey: page!.submitKey,
      source: mode === 'text' ? 'TEXT' : mode === 'url' ? 'URL' : 'SEARCH',
      songTitle,
      songArtist,
      videoId: mode === 'text' ? '' : (video?.videoId ?? ''),
      videoUrl: '',
      message,
      showNickname: anon === 'nick',
      nickname,
      turnstileToken,
    }
    let sent: Sent
    try {
      sent = await api<Sent>(`/api/boxes/${slug}/letters`, { method: 'POST', body })
    } catch (err) {
      // 쓴 토큰은 다시 쓸 수 없으니 위젯을 다시 돌려 새 토큰을 받아 둔다.
      if (turnstileToken) setResetKey((k) => k + 1)
      if (err instanceof ApiError && (err.code === 'TURNSTILE_REQUIRED' || err.code === 'TURNSTILE_FAILED')) {
        setBusy(false)
        if (!siteKey) {
          setFormError('페이지를 새로고침한 뒤 다시 보내 주세요.')
          return
        }
        waitingRef.current = true
        setChallenge(true)
        if (err.code === 'TURNSTILE_FAILED') setFormError(err.message)
        return
      }
      const msg = err instanceof ApiError ? err.message : '보내지 못했어요. 잠시 뒤에 다시 해 주세요.'
      setFormError(msg)
      toast(msg, 'err')
      setBusy(false)
      if (err instanceof ApiError) fieldFor(err)?.focus()
      return
    }
    // 저장소를 끈 웹뷰에서도 보낸 편지는 완료 화면으로 간다(location.state 로 넘긴다).
    try {
      sessionStorage.setItem(`ml-sent-${slug}`, JSON.stringify(sent))
    } catch {
      // 무시
    }
    navigate(`/b/${slug}/done`, { state: sent })
  }

  return (
    <div className="wrap stack-lg">
      <Profile
        compact
        kicker="누군가의 취향이, 나에게 닿는 곳"
        title={box.title}
        description={box.description}
        stats={[{ label: '도착한 편지', value: box.letterCount }]}
        sealed={box.sealed}
      />

      {box.owner && (
        <div className="notice">
          내 뮤직박스예요. <Link to={`/me/boxes/${box.ownerBoxId}`}>수신함 열기</Link>
        </div>
      )}
      {box.sealed && (
        <div className="sealed-box">
          <LockKeyhole size={26} />
          <div>
            <p className="small muted">봉인된 박스</p>
            <p className="when">{box.sealUntilText}에 열려요</p>
          </div>
        </div>
      )}
      {page.paused && <div className="notice warn">{page.pausedMessage}</div>}
      {formError && <div className="notice err">{formError}</div>}

      <form className="composer" onSubmit={submit}>
        <section className="section">
          <p className="section-title">
            <User size={16} />
            보내는 사람
          </p>
          <Seg
            value={anon}
            options={[
              { value: 'anon', label: '익명' },
              { value: 'nick', label: '별명' },
            ]}
            onChange={setAnon}
          />
          {anon === 'nick' && (
            <input ref={nicknameRef} className="input" style={{ marginTop: 8 }} maxLength={20} value={nickname} onChange={(e) => setNickname(e.target.value)} placeholder="별명 (20자)" aria-label="별명" autoFocus />
          )}
        </section>

        <section className="section">
          <p className="section-title">
            <Music2 size={16} />
            노래
          </p>
          {mode === 'text' && (
            <div className="pair">
              <input
                ref={titleRef}
                className="input"
                maxLength={SONG_MAX}
                value={songTitle}
                onChange={(e) => setSongTitle(e.target.value)}
                placeholder="노래 제목"
                aria-label="노래 제목"
                autoComplete="off"
                enterKeyHint="next"
                onKeyDown={(e) => {
                  if (composing(e)) return
                  if (e.key === 'Enter') {
                    e.preventDefault()
                    artistRef.current?.focus()
                  }
                }}
              />
              <input
                ref={artistRef}
                className="input"
                maxLength={ARTIST_MAX}
                value={songArtist}
                onChange={(e) => setSongArtist(e.target.value)}
                placeholder="가수"
                aria-label="가수"
                autoComplete="off"
                enterKeyHint="next"
                onKeyDown={(e) => {
                  if (composing(e)) return
                  if (e.key === 'Enter') {
                    e.preventDefault()
                    messageRef.current?.focus()
                  }
                }}
              />
            </div>
          )}
          {mode === 'search' && (
            <div>
              <div className="search-row">
                <input
                  className="input"
                  type="search"
                  value={q}
                  disabled={searchOff}
                  onChange={(e) => setQ(e.target.value)}
                  placeholder="노래 제목이나 가수"
                  aria-label="노래 검색"
                  autoComplete="off"
                  enterKeyHint="search"
                  onKeyDown={(e) => {
                    if (composing(e)) return
                    if (e.key === 'Enter') {
                      e.preventDefault()
                      void search()
                    }
                  }}
                />
                <button type="button" className="btn" disabled={searchOff || searching} onClick={search}>
                  검색
                </button>
              </div>
              {(searchStatus || searchOff) && <p className="help">{searchOff ? page.unavailableMessage : searchStatus}</p>}
              {results && results.length > 0 && !video && (
                <div className="results" aria-live="polite">
                  {results.map((item) => (
                    <button key={item.videoId} type="button" className="result" onClick={() => setVideo(item)}>
                      <img src={item.thumbnailUrl} alt="" loading="lazy" />
                      <span>
                        <span className="t">{item.title}</span>
                        <span className="c">{[item.channel, item.duration].filter(Boolean).join(' · ')}</span>
                      </span>
                    </button>
                  ))}
                  <p className="help">YouTube 검색 결과</p>
                </div>
              )}
            </div>
          )}
          {mode === 'url' && (
            <div>
              <div className="search-row">
                <input
                  className="input"
                  type="url"
                  value={url}
                  onChange={(e) => changeUrl(e.target.value)}
                  onPaste={(e) => {
                    // 붙여 넣은 값은 이벤트에서 바로 읽는다(처리기가 끝나면 currentTarget 이 비워진다).
                    const text = e.clipboardData.getData('text').trim()
                    if (!YT_URL.test(text)) return
                    e.preventDefault()
                    changeUrl(text, true)
                  }}
                  placeholder="유튜브 링크"
                  aria-label="유튜브 링크"
                  autoComplete="off"
                  inputMode="url"
                  onKeyDown={(e) => {
                    if (composing(e)) return
                    if (e.key === 'Enter') {
                      e.preventDefault()
                      void resolve(url)
                    }
                  }}
                />
                <button type="button" className="btn" onClick={() => resolve(url)}>
                  확인
                </button>
              </div>
              {urlStatus && <p className="help">{urlStatus}</p>}
            </div>
          )}
          {mode !== 'text' && video && (
            <div className="selected" aria-live="polite">
              <div className="row">
                <img src={video.thumbnailUrl} alt="" />
                <div className="grow">
                  <p style={{ fontWeight: 600, lineHeight: 1.35 }}>{video.title}</p>
                  <p className="small muted">{[video.channel, video.duration].filter(Boolean).join(' · ')}</p>
                </div>
              </div>
              <div className="row-wrap" style={{ marginTop: 10 }}>
                <button type="button" className="btn btn-xs" onClick={() => setPreview((p) => !p)}>
                  <Play size={13} />
                  미리 듣기
                </button>
                <button type="button" className="btn btn-xs btn-ghost" onClick={() => { setVideo(null); setPreview(false); askedRef.current = '' }}>
                  다시 고르기
                </button>
              </div>
              {preview && (
                <div className="player-frame" style={{ marginTop: 10 }}>
                  <iframe
                    src={`https://www.youtube-nocookie.com/embed/${video.videoId}?autoplay=1&playsinline=1&rel=0`}
                    title="YouTube 동영상 플레이어"
                    allow="autoplay; encrypted-media; picture-in-picture; fullscreen"
                    allowFullScreen
                  />
                </div>
              )}
            </div>
          )}
          <div className="pick-alt">
            {mode !== 'text' && (
              <button type="button" onClick={() => pick('text')}>
                <Pencil size={13} />
                직접 적기
              </button>
            )}
            {mode !== 'search' && (
              <button type="button" onClick={() => pick('search')}>
                <Search size={13} />
                유튜브에서 찾기
              </button>
            )}
            {mode !== 'url' && (
              <button type="button" onClick={() => pick('url')}>
                <Link2 size={13} />
                링크 붙여넣기
              </button>
            )}
          </div>
        </section>

        <section className="section">
          <label className="section-title" htmlFor="message" style={{ justifyContent: 'space-between' }}>
            <span className="row" style={{ gap: 8 }}>
              <Mail size={16} />
              편지
            </span>
            <span className={`counter${count(message) > MSG_MAX ? ' over' : ''}`}>
              {count(message)} / {MSG_MAX}
            </span>
          </label>
          <textarea ref={messageRef} id="message" className="textarea" maxLength={200} rows={4} value={message} onChange={(e) => setMessage(e.target.value)} placeholder="이 노래를 고른 이유 (선택)" />
        </section>

        <div>
          {formError && (
            <div className="notice err" role="alert" style={{ marginBottom: 12 }}>
              {formError}
            </div>
          )}
          {challenge && siteKey && (
            <div className="stack" style={{ marginBottom: 12 }} aria-live="polite">
              <p className="help" style={{ marginTop: 0 }}>보내기 전에 사람인지 확인할게요. 확인이 끝나면 바로 보내져요.</p>
              <Turnstile
                siteKey={siteKey}
                resetKey={resetKey}
                onToken={gotToken}
                onExpire={() => {
                  tokenRef.current = ''
                }}
                onFail={() => setChallengeFailed(true)}
              />
              {challengeFailed && (
                <div className="notice warn stack">
                  <p>확인 화면을 불러오지 못했어요. 앱 안에서 열었다면 크롬·사파리 같은 브라우저로 열어 다시 보내 주세요. 적은 내용은 옮겨지지 않아요.</p>
                  {inApp && externalUrl(inApp, window.location.href) && (
                    <a className="btn btn-sm" href={externalUrl(inApp, window.location.href) ?? undefined}>
                      브라우저로 열기
                    </a>
                  )}
                </div>
              )}
            </div>
          )}
          <ul className="send-notes help">
            <li>받은 사람이 이 편지를 공개 페이지·공유 카드로 올릴 수 있어요.</li>
            <li>
              악용 대응을 위해 브라우저 구분값·IP의 해시와 브라우저 정보를 {session?.retention.senderLogDays ?? 90}일 보관해요.{' '}
              <Link to="/p/privacy">개인정보처리방침</Link>
            </li>
          </ul>
          <button type="submit" className="btn btn-primary btn-lg btn-block" disabled={!ready || busy || page.paused}>
            <SendIcon size={17} />
            {busy ? '보내는 중…' : '보내기'}
          </button>
          <p className="help center">
            보낸 편지는 보낸 사람도 고치거나 지울 수 없어요. 문제가 있는 편지는 받은 사람이 지우거나 누구나 <Link to="/p/report">신고</Link>할 수 있어요.{' '}
            <Link to="/p/terms">이용약관</Link>
          </p>
        </div>
      </form>

      <nav className="row-wrap" style={{ justifyContent: 'center' }}>
        {page.showSongs && (
          <Link className="btn btn-sm btn-ghost" to={`/b/${slug}/songs`}>
            공개된 노래 {box.publishedCount}곡 보기
          </Link>
        )}
        <Link className="btn btn-sm btn-ghost" to="/me/boxes/new" onClick={() => beacon({ type: 'SEND_CTA_CLICK', box: slug, kind: 'send' })}>
          나도 뮤직박스 만들기
        </Link>
      </nav>
    </div>
  )
}
