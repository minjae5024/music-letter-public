import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api } from '../api'

/** 발신자 알림 신청 취소(메일의 링크). */
export default function Unsubscribe() {
  const { token = '' } = useParams()
  const [result, setResult] = useState<{ title: string; message: string } | null>(null)
  useEffect(() => {
    api<{ title: string; message: string }>(`/api/n/unsubscribe/${encodeURIComponent(token)}`, { method: 'POST' })
      .then(setResult)
      .catch(() => setResult({ title: '처리하지 못했어요', message: '링크가 올바르지 않거나 이미 처리됐어요.' }))
  }, [token])
  if (!result) return null
  return (
    <div className="wrap stack">
      <h1>{result.title}</h1>
      <p className="muted">{result.message}</p>
      <div>
        <Link className="btn" to="/">
          처음으로
        </Link>
      </div>
    </div>
  )
}
