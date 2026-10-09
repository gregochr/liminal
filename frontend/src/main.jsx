import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './styles.css'
import App from './App.jsx'
import NotifyProvider from './notify/NotifyProvider.jsx'

// NotifyProvider sits above App so a failure raised while the login screen is showing
// (a 401 bouncing the user out) still has somewhere to appear.
createRoot(document.getElementById('root')).render(
  <StrictMode>
    <NotifyProvider>
      <App />
    </NotifyProvider>
  </StrictMode>,
)
