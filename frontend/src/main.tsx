import React from 'react'
import ReactDOM from 'react-dom/client'
import App from './App'
import { captureUtm } from './attribution'
import './styles.css'

// 화면이 뜨기 전에 처음 들어온 주소의 utm 을 저장한다(자식 화면의 첫 요청보다 먼저).
captureUtm(window.location.search)

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
)
