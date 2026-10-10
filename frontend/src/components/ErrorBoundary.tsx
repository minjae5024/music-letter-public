import { Component, type ErrorInfo, type ReactNode } from 'react'

type State = { failed: boolean }

/** 화면 코드가 그리다 멈추면 빈 화면 대신 다시 불러오기 버튼을 보여 준다. */
export default class ErrorBoundary extends Component<{ children: ReactNode }, State> {
  state: State = { failed: false }

  static getDerivedStateFromError(): State {
    return { failed: true }
  }

  componentDidCatch(error: unknown, info: ErrorInfo) {
    console.error('render failed', error, info.componentStack)
  }

  render() {
    if (!this.state.failed) return this.props.children
    return (
      <main className="wrap stack" style={{ paddingTop: 48 }}>
        <h1>화면을 그리지 못했어요</h1>
        <div>
          <button type="button" className="btn btn-primary" onClick={() => window.location.reload()}>
            다시 불러오기
          </button>
        </div>
      </main>
    )
  }
}
