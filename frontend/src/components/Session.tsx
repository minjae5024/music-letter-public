import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react'
import { api, setCsrfRefresher, setCsrfToken } from '../api'
import type { Session } from '../types'

type Ctx = { session: Session | null; loading: boolean; refresh: () => Promise<void> }

const SessionContext = createContext<Ctx>({ session: null, loading: true, refresh: async () => {} })

const ATTEMPTS = 3

export function SessionProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<Session | null>(null)
  const [loading, setLoading] = useState(true)

  // 셀룰러가 잠깐 끊긴 때처럼 한 번 실패해도 CSRF 토큰 없이 남지 않게, 조금씩 늦춰 세 번까지 받는다.
  const refresh = useCallback(async () => {
    try {
      for (let attempt = 1; ; attempt++) {
        try {
          const s = await api<Session>('/api/session')
          setCsrfToken(s.csrfToken)
          setSession(s)
          return
        } catch {
          if (attempt >= ATTEMPTS) return
          await new Promise((resolve) => setTimeout(resolve, 600 * attempt))
        }
      }
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    setCsrfRefresher(refresh)
    void refresh()
    return () => setCsrfRefresher(null)
  }, [refresh])

  return <SessionContext.Provider value={{ session, loading, refresh }}>{children}</SessionContext.Provider>
}

export function useSession() {
  return useContext(SessionContext)
}
