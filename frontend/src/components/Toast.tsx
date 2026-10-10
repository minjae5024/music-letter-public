import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react'
import { AlertCircle, Check } from 'lucide-react'

type ToastState = { text: string; kind: 'ok' | 'err'; id: number } | null
type Ctx = { toast: (text: string, kind?: 'ok' | 'err') => void }

const ToastContext = createContext<Ctx>({ toast: () => {} })

export function ToastProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<ToastState>(null)

  const toast = useCallback((text: string, kind: 'ok' | 'err' = 'ok') => {
    setState({ text, kind, id: Date.now() })
  }, [])

  useEffect(() => {
    if (!state) return
    const t = setTimeout(() => setState(null), 3200)
    return () => clearTimeout(t)
  }, [state])

  return (
    <ToastContext.Provider value={{ toast }}>
      {children}
      {state && (
        <div role={state.kind === 'err' ? 'alert' : 'status'} className={`toast ${state.kind}`}>
          {state.kind === 'err' ? <AlertCircle size={17} /> : <Check size={17} />}
          {state.text}
        </div>
      )}
    </ToastContext.Provider>
  )
}

export function useToast() {
  return useContext(ToastContext)
}
