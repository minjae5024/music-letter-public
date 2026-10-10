import { Link } from 'react-router-dom'

const TITLES: Record<number, string> = {
  400: '요청을 처리하지 못했어요',
  403: '들어갈 수 없는 곳이에요',
  404: '페이지를 찾을 수 없어요',
  410: '닫힌 뮤직박스예요',
  451: '가려진 편지예요',
  429: '잠시 뒤에 다시 해 주세요',
}

export default function ErrorPage({ status, message }: { status: number; message?: string }) {
  const title = TITLES[status] ?? '잠시 문제가 생겼어요'
  const showMessage = message && [400, 403, 429, 410, 451].includes(status) && message !== title
  return (
    <div className="wrap stack">
      <p className="small muted">{status}</p>
      <h1>{title}</h1>
      {showMessage && <p className="muted">{message}</p>}
      <div className="row-wrap">
        {/* 서버 오류나 연결 끊김(500 이상)은 다시 불러오면 풀리는 일이 많다. */}
        {status >= 500 && (
          <button type="button" className="btn btn-primary" onClick={() => window.location.reload()}>
            다시 시도
          </button>
        )}
        <Link className="btn" to="/">
          처음으로
        </Link>
      </div>
    </div>
  )
}
