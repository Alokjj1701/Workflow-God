import React from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import { haptic } from './ui'
import './theme'
import './styles.css'

// Glass sheen follows the pointer: each glass surface gets its local pointer position.
document.addEventListener('pointermove', (e) => {
  const el = (e.target as Element).closest?.('.glass') as HTMLElement | null
  if (!el) return
  const r = el.getBoundingClientRect()
  el.style.setProperty('--mx', `${e.clientX - r.left}px`)
  el.style.setProperty('--my', `${e.clientY - r.top}px`)
}, { passive: true })

// A light tap on every press of a button, row or choice. Outcomes add their own (success / warn).
document.addEventListener('pointerdown', (e) => {
  const el = (e.target as Element).closest?.('button:not(:disabled), .row-item, .choice, .toggle, .dropzone')
  if (el) haptic('tap')
  // ink ripple from the fingertip
  const btn = (e.target as Element).closest?.('.btn:not(:disabled)') as HTMLElement | null
  if (!btn || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const r = btn.getBoundingClientRect()
  const dot = document.createElement('span')
  dot.className = 'ripple'
  dot.style.setProperty('--x', `${e.clientX - r.left}px`)
  dot.style.setProperty('--y', `${e.clientY - r.top}px`)
  dot.style.setProperty('--d', `${Math.hypot(r.width, r.height) * 2}px`)
  btn.appendChild(dot)
  dot.addEventListener('animationend', () => dot.remove(), { once: true })
}, { passive: true })

createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
)
