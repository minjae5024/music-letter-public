import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Link2, LockKeyhole, Mail, Music2, Pencil, Play, Search, Send as SendIcon, User } from 'lucide-react'
import { api, ApiError, beacon } from '../api'
import type { SearchItem, SendPage, SendRequest, Sent } from '../types'
import { Profile, Seg, Spinner, count } from '../components/Ui'
import { useSession } from '../components/Session'
import Turnstile from '../components/Turnstile'
import { YoutubeIcon, YoutubeTerms } from '../components/YoutubeIcon'
import { detectInApp, externalUrl } from '../inapp'
import { utmParams } from '../attribution'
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

/**
 * 적던 내용. 앱 안 브라우저는 유튜브에 다녀오거나 봇 확인 화면으로 넘어갔다 돌아올 때 화면을 새로 그려 입력이 사라지므로
 * 같은 탭 안에서만 남는 sessionStorage 에 둔다. 고른 영상은 링크만 남기고 돌아와서 다시 확인한다.
 */
type Draft = { mode: Mode; anon: 'anon' | 'nick'; nickname: string; songTitle: string; songArtist: string; message: string; url: string }

function draftKey(slug: string) {
  return `ml-draft-${slug}`
}

function readDraft(slug: string): Partial<Draft> {
  try {
    const raw = sessionStorage.getItem(draftKey(slug))
    return raw ? (JSON.parse(raw) as Partial<Draft>) : {}
  } catch {
    return {}
  }
}

export default function Send() {
  const { slug = '' } = useParams()
  const navigate = useNavigate()
  const { session } = useSession()
  const siteKey = session?.site.turnstileSiteKey ?? null
  const inApp = useMemo(() => detectInApp(), [])
  const [draft] = useState(() => readDraft(slug))
  const [page, setPage] = useState<SendPage | null>(null)
  const [error, setError] = useState<ApiError | null>(null)

  const [anon, setAnon] = useState<'anon' | 'nick'>(draft.anon === 'nick' ? 'nick' : 'anon')
  const [nickname, setNickname] = useState(draft.nickname ?? '')
  const [mode, setMode] = useState<Mode>(draft.mode === 'search' || draft.mode === 'url' ? draft.mode : 'text')
  const [songTitle, setSongTitle] = useState(draft.songTitle ?? '')
  const [songArtist, setSongArtist] = useState(draft.songArtist ?? '')
  const [message, setMessage] = useState(draft.message ?? '')
  const [video, setVideo] = useState<SearchItem | null>(null)
  const [preview, setPreview] = useState(false)
  const [q, setQ] = useState('')
  const [results, setResults] = useState<SearchItem[] | null>(null)
  const [searchStatus, setSearchStatus] = useState('')
  const [searchOff, setSearchOff] = useState(false)
  const [searching, setSearching] = useState(false)
  const [url, setUrl] = useState(draft.url ?? '')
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
  const submitRef = useRef<HTMLButtonElement>(null)
  const [submitBelow, setSubmitBelow] = useState(false) // 보내기 버튼이 화면 아래 밖에 있는지(휴대폰 고정 버튼용)
  const searchingRef = useRef(false)
  const searchedRef = useRef('') // 결과를 받은 마지막 검색어
  const askedRef = useRef('') // 마지막으로 확인을 요청한 링크
  const resolveSeq = useRef(0) // 늦게 온 링크 확인 응답을 버리는 번호
  const urlTimer = useRef<number | undefined>(undefined)

  useEffect(() => () => window.clearTimeout(urlTimer.current), [])

  useEffect(() => {
    const q = new URLSearchParams(utmParams()).toString()
    api<SendPage>(`/api/boxes/${slug}${q ? `?${q}` : ''}`)
      .then((p) => {
        setPage(p)
        setSearchOff(!p.searchAvailable)
      })
      .catch((e) => setError(e instanceof ApiError ? e : new ApiError(500, 'ERROR', '')))
  }, [slug])

  // 적던 내용을 남겨 둔다. 모두 비었으면 지운다. 저장소를 끈 웹뷰에서는 조용히 넘어간다.
  useEffect(() => {
    try {
      if (!songTitle && !songArtist && !message && !nickname && !url && mode === 'text' && anon === 'anon') {
        sessionStorage.removeItem(draftKey(slug))
      } else {
        const d: Draft = { mode, anon, nickname, songTitle, songArtist, message, url }
        sessionStorage.setItem(draftKey(slug), JSON.stringify(d))
      }
    } catch {
      // 무시
    }
  }, [slug, mode, anon, nickname, songTitle, songArtist, message, url])

  // 돌아왔을 때 남겨 둔 링크는 다시 확인해 고른 영상으로 되돌린다(영상 자체는 저장하지 않는다).
  useEffect(() => {
    if (page && mode === 'url' && url && YT_URL.test(url.trim()) && !askedRef.current) void resolve(url)
  }, [page]) // 처음 자료가 온 뒤 한 번만

  // 보내기 버튼이 화면 아래로 벗어나 있으면 휴대폰에서 고정 버튼을 보인다.
  useEffect(() => {
    const el = submitRef.current
    if (!el || !('IntersectionObserver' in window)) return
    const observer = new IntersectionObserver(([e]) => setSubmitBelow(!e.isIntersecting && e.boundingClientRect.top > 0))
    observer.observe(el)
    return () => observer.disconnect()
  }, [page])

  if (error) return <ErrorPage status={error.status} message={error.message} />
  if (!page) return <div className="wrap"><Spinner /></div>
  const { box } = page

  const songReady = mode === 'text' ? count(songTitle.trim()) > 0 && count(songTitle) <= SONG_MAX : video !== null
  const ready = songReady && count(message) <= MSG_MAX && count(songArtist) <= ARTIST_MAX && (anon === 'anon' || nickname.trim())

  /** 보내기 버튼 바로 위 한 줄: 아직 못 보내면 그 이유, 보낼 수 있으면 어떻게 도착하는지. */
  const hint = page.paused
    ? '지금은 편지를 받지 않는 박스예요.'
    : !songReady
      ? mode === 'text'
        ? '노래 제목을 적으면 보낼 수 있어요.'
        : '노래를 고르면 보낼 수 있어요.'
      : count(message) > MSG_MAX
        ? `편지가 ${MSG_MAX}자를 넘었어요.`
        : anon === 'nick' && !nickname.trim()
          ? '별명을 적으면 보낼 수 있어요.'
          : box.sealed
            ? `${box.sealUntilText}에 열리는 박스예요. 보낸 뒤엔 고칠 수 없어요.`
            : anon === 'anon'
              ? '익명으로 바로 도착해요. 보낸 뒤엔 고칠 수 없어요.'
              : `'${nickname.trim()}' 별명으로 도착해요. 보낸 뒤엔 고칠 수 없어요.`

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
      // 보내기 화면이 준 토큰(이 박스·이 브라우저에 묶임, 6시간)을 붙인다. 지나면 서버가 새로 고치라고 알려 준다.
      const r = await api<{ status: string; message?: string; items?: SearchItem[] }>(
        `/api/yt/search?q=${encodeURIComponent(term)}&t=${encodeURIComponent(page!.searchToken)}`,
      )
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
      const r = await api<{ status: string; item: SearchItem }>('/api/yt/resolve', { method: 'POST', body: { url: u, token: page!.searchToken } })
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
      // 오류는 버튼 위 한 곳에만 보인다(role=alert 가 읽어 준다). 칸을 알 수 있으면 그 칸으로 간다.
      setFormError(err instanceof ApiError ? err.message : '보내지 못했어요. 잠시 뒤에 다시 해 주세요.')
      setBusy(false)
      if (err instanceof ApiError) fieldFor(err)?.focus()
      return
    }
    // 저장소를 끈 웹뷰에서도 보낸 편지는 완료 화면으로 간다(location.state 로 넘긴다).
    try {
      sessionStorage.removeItem(draftKey(slug))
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
        title={box.title}
        description={box.description}
        stats={[{ label: '도착한 편지', value: box.letterCount }]}
        sealed={box.sealed}
        foot={box.owner ? undefined : '가입 없이, 익명으로 노래 한 곡과 짧은 편지를 보낼 수 있어요.'}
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
            <p className="small muted">열리기 전</p>
            <p className="when">{box.sealUntilText}에 열려요</p>
          </div>
        </div>
      )}
      {page.paused && <div className="notice warn">{page.pausedMessage}</div>}

      <form className="composer" onSubmit={submit}>
        <section className="section">
          <h2 className="section-title">
            <User size={16} />
            보내는 사람
          </h2>
          <Seg
            label="보내는 사람 표시"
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
          <h2 className="section-title">
            <Music2 size={16} />
            노래
          </h2>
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
                  <div className="yt-attr">
                    <a href={`https://www.youtube.com/results?search_query=${encodeURIComponent(q.trim())}`} target="_blank" rel="noopener">
                      <YoutubeIcon />
                      YouTube에서 더 보기
                    </a>
                    <p className="help">연령 제한·라이브·어린이용 영상과 퍼가기가 막힌 영상은 보낼 수 없어요. YouTube가 아니라 Music Letter의 제한이에요.</p>
                  </div>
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
                <a className="btn btn-xs btn-ghost" href={`https://www.youtube.com/watch?v=${video.videoId}`} target="_blank" rel="noopener">
                  <YoutubeIcon height={14} />
                  YouTube에서 보기
                </a>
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
          {mode !== 'text' && (
            <p className="help yt-terms">
              <YoutubeTerms lead="노래 검색과 재생에는 YouTube API 서비스를 써요. 검색하거나 보내면 YouTube 서비스 약관에 동의한 것으로 봐요." />
            </p>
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
          <h2 className="section-title" style={{ justifyContent: 'space-between' }}>
            <label htmlFor="message" className="row" style={{ gap: 8 }}>
              <Mail size={16} />
              편지
            </label>
            <span id="message-count" className={`counter${count(message) > MSG_MAX ? ' over' : ''}`}>
              {count(message)} / {MSG_MAX}
            </span>
          </h2>
          {/* 글자 수는 입력 길이가 아니라 count()(코드 포인트)로 세므로 maxLength 는 넉넉히 두고 넘으면 보내기만 막는다. */}
          <textarea ref={messageRef} id="message" className="textarea" maxLength={200} rows={4} value={message} onChange={(e) => setMessage(e.target.value)} placeholder="이 노래를 고른 이유 (선택)" aria-describedby="message-count" />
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
          <p id="send-hint" className="help center" style={{ margin: '0 0 10px' }}>
            {hint}
          </p>
          <button ref={submitRef} type="submit" className="btn btn-primary btn-lg btn-block" disabled={!ready || busy || page.paused} aria-describedby="send-hint">
            <SendIcon size={17} />
            {busy ? '보내는 중…' : '보내기'}
          </button>
          <details className="fine">
            <summary>공개·보관 안내</summary>
            <ul>
              <li>받은 사람이 이 편지를 공개 페이지·공유 카드에 올릴 수 있어요.</li>
              <li>
                보낸 편지는 보낸 사람도 고치거나 지울 수 없어요. 문제가 있는 편지는 받은 사람이 지우거나 누구나 <Link to="/p/report">신고</Link>할 수 있어요.
              </li>
              <li>
                <YoutubeTerms lead="유튜브에서 고른 노래의 검색·정보·재생은 YouTube API 서비스로 하고, 영상 정보는 30일마다 다시 받아요." />
              </li>
              <li>
                악용에 대응하기 위해 브라우저 구분값과 IP 주소를 알아볼 수 없게 바꾼 값(해시)으로 {session?.retention.senderLogDays ?? 90}일 보관해요.{' '}
                <Link to="/p/privacy">개인정보처리방침</Link> · <Link to="/p/terms">이용약관</Link>
              </li>
            </ul>
          </details>
        </div>
        {/* 휴대폰에서 보내기 버튼이 화면 아래 밖에 있고 보낼 준비가 됐으면 아래에 붙는 버튼(720px 이상에서는 숨김). */}
        {ready && !busy && !page.paused && submitBelow && (
          <button type="submit" className="btn btn-primary btn-lg sticky-cta show" aria-hidden="true" tabIndex={-1}>
            <SendIcon size={17} />
            보내기
          </button>
        )}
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
