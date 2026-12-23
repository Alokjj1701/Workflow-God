import React, { ReactNode, useEffect, useRef, useState } from 'react'
import { flushSync } from 'react-dom'
import { Person, statusWord } from './api'
import { Theme, currentTheme, setTheme } from './theme'

// ── Haptics ──────────────────────────────────────────────────────────────────
// Android/Chrome: the Vibration API. iOS 18+: Safari has no vibration API, but toggling a
// native <input switch> plays the system haptic, so a hidden one is clicked instead.
let iosSwitch: HTMLLabelElement | null = null
const canVibrate = typeof navigator !== 'undefined' && 'vibrate' in navigator
const isIOS = typeof navigator !== 'undefined' && /iP(hone|ad|od)/.test(navigator.userAgent)

export function haptic(kind: 'tap' | 'success' | 'warn' = 'tap') {
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  if (canVibrate) {
    navigator.vibrate(kind === 'tap' ? 8 : kind === 'success' ? [12, 60, 18] : [24, 50, 24])
    return
  }
  if (!isIOS) return
  if (!iosSwitch) {
    iosSwitch = document.createElement('label')
    iosSwitch.setAttribute('aria-hidden', 'true')
    iosSwitch.style.display = 'none'
    const input = document.createElement('input')
    input.type = 'checkbox'
    input.setAttribute('switch', '')
    iosSwitch.appendChild(input)
    document.body.appendChild(iosSwitch)
  }
  iosSwitch.click()
  if (kind !== 'tap') setTimeout(() => iosSwitch?.click(), 90)
}

// ── Time ─────────────────────────────────────────────────────────────────────
export { ago } from './time'

// The browser tab's title: the screen, then the workspace, so a row of tabs can be told apart.
let titleEnd = 'Workflow God'
let unreadCount = 0
const COUNT = /^\(\d+\+?\) /
export function setTitleEnd(workspace: string | null | undefined) {
  titleEnd = workspace || 'Workflow God'
}
/** Puts the number of unread notifications in front of the tab title, like "(3) My work · Acme". */
export function setTitleCount(n: number) {
  unreadCount = n
  const bare = document.title.replace(COUNT, '')
  document.title = n > 0 ? `(${n > 99 ? '99+' : n}) ${bare}` : bare
}
/** Sets the tab title while the screen shows; undefined leaves it to a screen further down (case and task pages). */
export function useTitle(title: string | null | undefined) {
  useEffect(() => {
    if (title === undefined) return
    document.title = title ? `${title} · ${titleEnd}` : titleEnd
    setTitleCount(unreadCount)
  }, [title])
}

/**
 * For answers to searches typed as you go: runs fn only while the screen still wants this answer, so
 * a slow reply to an earlier search can't overwrite a newer one. Set live.current = false when asking again.
 */
export function whileLive<T>(live: { current: boolean }, fn: (value: T) => void): (value: T) => void {
  return (value) => { if (live.current) fn(value) }
}

export const fullDate = (iso: string | null) =>
  iso ? new Date(iso).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' }) : ''

export function greeting() {
  const h = new Date().getHours()
  return h < 5 ? 'Still up' : h < 12 ? 'Good morning' : h < 17 ? 'Good afternoon' : 'Good evening'
}

// ── Status ───────────────────────────────────────────────────────────────────
const TONE: Record<string, string> = {
  ACTIVE: 'live', OPEN: 'live',
  COMPLETED: 'good', DONE: 'good', SUBMITTED: 'good',
  RETURNED: 'warn',
  REJECTED: 'bad',
  PENDING: 'quiet', SKIPPED: 'quiet', CANCELLED: 'quiet',
}
const LABEL: Record<string, string> = { ACTIVE: 'In progress', PENDING: 'Not started', OPEN: 'Open' }
export const tone = (s: string | null) => (s ? TONE[s] || 'quiet' : 'quiet')
export function Status({ s }: { s: string | null }) {
  return <span className={'status ' + tone(s)}>{s ? LABEL[s] || statusWord(s) : 'Not started'}</span>
}

// ── People ───────────────────────────────────────────────────────────────────
// Golden-angle spacing by position in the team list keeps every colour distinct.
export function Avatar({ name, index, lg }: { name: string; index: number; lg?: boolean }) {
  const initials = name.split(/\s+/).map((w) => w[0]).slice(0, 2).join('').toUpperCase()
  return <span className={'avatar' + (lg ? ' lg' : '')} style={{ ['--h' as string]: Math.round((index * 137.508 + 172) % 360) }}>{initials}</span>
}

export function PersonSwitcher({ people, value, onChange }: { people: Person[]; value: string; onChange: (id: string) => void }) {
  const [open, setOpen] = useState(false)
  const ref = useRef<HTMLDivElement>(null)
  const me = people.find((p) => p.id === value)

  useEffect(() => {
    if (!open) return
    const away = (e: PointerEvent) => { if (!ref.current?.contains(e.target as Node)) setOpen(false) }
    const key = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false)
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault()
        const items = Array.from(ref.current?.querySelectorAll<HTMLButtonElement>('.menu-item') || [])
        const i = items.indexOf(document.activeElement as HTMLButtonElement)
        items[(i + (e.key === 'ArrowDown' ? 1 : items.length - 1)) % items.length]?.focus()
      }
    }
    document.addEventListener('pointerdown', away)
    document.addEventListener('keydown', key)
    ref.current?.querySelector<HTMLButtonElement>('.menu-item[aria-checked="true"]')?.focus()
    return () => { document.removeEventListener('pointerdown', away); document.removeEventListener('keydown', key) }
  }, [open])

  if (!me) return null
  return (
    <div className={'switcher' + (open ? ' open' : '')} ref={ref}>
      <button className="switcher-btn" aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen(!open)}>
        <Avatar name={me.name} index={people.indexOf(me)} />
        <span className="who-text">
          <span className="who-name">{me.name}</span>
          <span className="who-role">{me.groups.join(', ')}</span>
        </span>
        <Icon.chevron />
      </button>
      {open && (
        <div className="menu glass" role="menu">
          <div className="menu-label">Working as</div>
          {people.map((p, i) => (
            <button key={p.id} className="menu-item" role="menuitemradio" aria-checked={p.id === value}
              onClick={() => { setOpen(false); if (p.id !== value) onChange(p.id) }}>
              <Avatar name={p.name} index={i} lg />
              <span>
                <div className="who-name">{p.name}</div>
                <div className="who-role">{p.groups.join(', ')}{p.admin && ' · admin'}</div>
              </span>
              {p.id === value && <span className="tick"><Icon.check /></span>}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

// ── Bits ─────────────────────────────────────────────────────────────────────
/**
 * The dimmed backdrop behind a pop-up box or side sheet. It moves keyboard focus into the box,
 * keeps Tab inside it, closes on Escape (and on a click outside, unless backdropCloses is false),
 * and puts focus back where it was when the box closes.
 */
export function Scrim({ onClose, className, backdropCloses = true, children }: { onClose: () => void; className?: string; backdropCloses?: boolean; children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null)
  const close = useRef(onClose)
  close.current = onClose
  useEffect(() => {
    const back = document.activeElement as HTMLElement | null
    const box = ref.current
    if (box && !box.contains(document.activeElement)) {
      const first = box.querySelector<HTMLElement>('[autofocus], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), button:not([disabled]), a[href], [tabindex]:not([tabindex="-1"])')
      ;(first || box.querySelector<HTMLElement>('[role="dialog"]'))?.focus({ preventScroll: true })
    }
    return () => { if (back && document.contains(back)) back.focus({ preventScroll: true }) }
  }, [])
  const keys = (e: React.KeyboardEvent) => {
    if (e.key === 'Escape') { e.stopPropagation(); close.current() }
    if (e.key !== 'Tab' || !ref.current) return
    const all = Array.from(ref.current.querySelectorAll<HTMLElement>('input:not([disabled]), select:not([disabled]), textarea:not([disabled]), button:not([disabled]), a[href], [tabindex]:not([tabindex="-1"])'))
      .filter((el) => el.offsetParent !== null)
    if (!all.length) return
    const first = all[0], last = all[all.length - 1]
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus() }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus() }
  }
  return (
    <div ref={ref} className={'report-scrim' + (className ? ' ' + className : '')} onKeyDown={keys}
      onClick={backdropCloses ? (e) => { if (e.target === e.currentTarget) close.current() } : undefined}>
      {children}
    </div>
  )
}

/** True while the page is being printed, so folded parts can open up for the paper copy. */
export function usePrinting() {
  const [printing, setPrinting] = useState(false)
  useEffect(() => {
    const on = () => flushSync(() => setPrinting(true))
    const off = () => setPrinting(false)
    window.addEventListener('beforeprint', on)
    window.addEventListener('afterprint', off)
    return () => { window.removeEventListener('beforeprint', on); window.removeEventListener('afterprint', off) }
  }, [])
  return printing
}

export function Callout({ kind, children }: { kind: 'note' | 'error' | 'info'; children: ReactNode }) {
  const I = kind === 'error' ? Icon.alert : kind === 'note' ? Icon.flag : Icon.lock
  return <div className={'callout ' + kind} role={kind === 'error' ? 'alert' : undefined}><I />{children}</div>
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return <div className="empty"><div className="empty-orb" /><div><b>{title}</b>{children && <span>{children}</span>}</div></div>
}

export function Skeleton({ rows = 3, title }: { rows?: number; title?: boolean }) {
  return (
    <div className="skeleton" aria-label="Loading">
      {title && <div className="skel title" />}
      {Array.from({ length: rows }, (_, i) => <div key={i} className="skel block" style={{ opacity: 1 - i * 0.22 }} />)}
    </div>
  )
}

export function BrandMark() {
  return (
    <svg className="brand-mark" viewBox="0 0 32 32" fill="none" aria-hidden="true">
      <defs>
        <linearGradient id="bm" x1="4" y1="4" x2="28" y2="28" gradientUnits="userSpaceOnUse">
          <stop style={{ stopColor: 'var(--mark-1)' }} />
          <stop offset="0.55" style={{ stopColor: 'var(--mark-2)' }} />
          <stop offset="1" style={{ stopColor: 'var(--mark-3)' }} />
        </linearGradient>
      </defs>
      <path d="M7 9.5c6 0 6 13 12 13s6-13 6-13" stroke="url(#bm)" strokeWidth="2.2" strokeLinecap="round" />
      <circle cx="7" cy="9.5" r="3" style={{ fill: 'var(--mark-1)' }} />
      <circle cx="19" cy="22.5" r="3" style={{ fill: 'var(--mark-2)' }} />
      <circle cx="25" cy="9.5" r="3" style={{ fill: 'var(--mark-3)' }} />
    </svg>
  )
}

// ── Theme switch ─────────────────────────────────────────────────────────────
export function ThemeSwitch() {
  const [theme, setT] = useState<Theme>(currentTheme)
  const flip = (e: React.MouseEvent<HTMLButtonElement>) => {
    const next: Theme = theme === 'light' ? 'dark' : 'light'
    const r = e.currentTarget.getBoundingClientRect()
    setTheme(next, { x: r.left + r.width / 2, y: r.top + r.height / 2 })
    setT(next)
    haptic('success')
  }
  const sun = <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round"><circle cx="8" cy="8" r="3" /><path d="M8 1.5v1.3M8 13.2v1.3M1.5 8h1.3M13.2 8h1.3M3.4 3.4l.9.9M11.7 11.7l.9.9M3.4 12.6l.9-.9M11.7 4.3l.9-.9" /></svg>
  const moon = <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinejoin="round"><path d="M13.5 9.6A5.6 5.6 0 0 1 6.4 2.5a5.6 5.6 0 1 0 7.1 7.1Z" /></svg>
  return (
    <button type="button" className="theme-switch" role="switch" aria-checked={theme === 'light'}
      aria-label={theme === 'light' ? 'Switch to dark theme' : 'Switch to light theme'} title={theme === 'light' ? 'Dark' : 'Light'} onClick={flip}>
      <span className="ts-icon ts-sun">{sun}</span>
      <span className="ts-icon ts-moon">{moon}</span>
      <span className="ts-knob">{theme === 'light' ? sun : moon}</span>
    </button>
  )
}

// ── Icons (1.6px stroke, 16px) ───────────────────────────────────────────────
const svg = (d: ReactNode, size = 16) => () => (
  <svg width={size} height={size} viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{d}</svg>
)
export const Icon = {
  arrow: svg(<path d="M3 8h10M9 4l4 4-4 4" />),
  back: svg(<path d="M13 8H3M7 4 3 8l4 4" />),
  chevron: svg(<path d="m4 6 4 4 4-4" />, 14),
  check: svg(<path d="m3.5 8.5 3 3 6-7" />),
  plus: svg(<path d="M8 3v10M3 8h10" />),
  alert: svg(<><circle cx="8" cy="8" r="6.2" /><path d="M8 5v3.4M8 10.9v.1" /></>),
  flag: svg(<path d="M3.5 14V2.5m0 0h8l-1.8 3 1.8 3h-8" />),
  lock: svg(<><rect x="3" y="7" width="10" height="7" rx="2" /><path d="M5.5 7V5a2.5 2.5 0 0 1 5 0v2" /></>),
  undo: svg(<path d="M6 3.5 2.5 7 6 10.5M2.5 7H10a3.5 3.5 0 0 1 0 7H8" />),
  x: svg(<path d="m4 4 8 8M12 4l-8 8" />),
  clip: svg(<path d="m13.2 7.4-5.6 5.6a3.4 3.4 0 0 1-4.8-4.8l5.9-5.9a2.3 2.3 0 0 1 3.2 3.2L6.1 11.3a1.1 1.1 0 0 1-1.6-1.6l5.3-5.3" />),
  upload: svg(<path d="M8 10.5V2.5M4.5 6 8 2.5 11.5 6M2.5 10.5v1.5a1.5 1.5 0 0 0 1.5 1.5h8a1.5 1.5 0 0 0 1.5-1.5v-1.5" />),
  shield: svg(<><path d="M8 1.8 2.8 3.8v4c0 3.1 2.2 5.4 5.2 6.4 3-1 5.2-3.3 5.2-6.4v-4z" /><path d="m5.7 8 1.6 1.6 3-3.2" /></>),
  pen: svg(<path d="M10.5 2.5 13.5 5.5 5.5 13.5H2.5v-3z" />),
  user: svg(<><circle cx="8" cy="5.5" r="2.7" /><path d="M2.8 14c.6-2.6 2.7-4.2 5.2-4.2s4.6 1.6 5.2 4.2" /></>),
  clock: svg(<><circle cx="8" cy="8" r="6.2" /><path d="M8 4.8V8l2.2 1.4" /></>),
  layers: svg(<path d="M8 2 1.8 5.3 8 8.6l6.2-3.3zM1.8 8.2 8 11.5l6.2-3.3M1.8 11 8 14.3l6.2-3.3" />),
  up: svg(<path d="m4 10 4-4 4 4" />),
  down: svg(<path d="m4 6 4 4 4-4" />),
  trash: svg(<path d="M2.8 4.3h10.4M6.3 4.3V2.8h3.4v1.5M4.2 4.3l.6 8.9h6.4l.6-8.9M6.7 6.8v4M9.3 6.8v4" />),
  code: svg(<path d="M5.5 4.5 2 8l3.5 3.5M10.5 4.5 14 8l-3.5 3.5M9 3 7 13" />),
  users: svg(<><circle cx="6" cy="5.5" r="2.3" /><path d="M1.8 13.5c.5-2.3 2.2-3.6 4.2-3.6s3.7 1.3 4.2 3.6M10.5 3.4a2.3 2.3 0 0 1 0 4.3M12 9.9c1.2.5 2 1.7 2.3 3.6" /></>),
  list: svg(<path d="M6 4h8M6 8h8M6 12h8M2.5 4h.01M2.5 8h.01M2.5 12h.01" />),
  link: svg(<><path d="M6.6 9.4a2.6 2.6 0 0 0 3.7 0l2.3-2.3a2.6 2.6 0 0 0-3.7-3.7l-.9.9" /><path d="M9.4 6.6a2.6 2.6 0 0 0-3.7 0L3.4 8.9a2.6 2.6 0 0 0 3.7 3.7l.9-.9" /></>),
  copy: svg(<><rect x="5.5" y="5.5" width="8" height="8" rx="1.6" /><path d="M10.5 5.5V3.6c0-.9-.7-1.6-1.6-1.6H3.6C2.7 2 2 2.7 2 3.6v5.3c0 .9.7 1.6 1.6 1.6h1.9" /></>),
  gear: svg(<><circle cx="8" cy="8" r="2.2" /><path d="M8 1.8v1.6M8 12.6v1.6M3.6 3.6l1.1 1.1M11.3 11.3l1.1 1.1M1.8 8h1.6M12.6 8h1.6M3.6 12.4l1.1-1.1M11.3 4.7l1.1-1.1" /></>),
  flow: svg(<><rect x="1.8" y="2.5" width="4.5" height="3.5" rx="1" /><rect x="9.7" y="2.5" width="4.5" height="3.5" rx="1" /><rect x="5.7" y="10" width="4.5" height="3.5" rx="1" /><path d="M6.3 4.25h3.4M4 6v2.2c0 .8.6 1.4 1.4 1.4H8M12 6v2.2c0 .8-.6 1.4-1.4 1.4H8" /></>),
  play: svg(<path d="M4.5 2.8v10.4L13 8z" />),
  eye: svg(<><path d="M1.5 8s2.4-4.5 6.5-4.5S14.5 8 14.5 8s-2.4 4.5-6.5 4.5S1.5 8 1.5 8z" /><circle cx="8" cy="8" r="1.9" /></>),
  branch: svg(<><circle cx="4" cy="3.5" r="1.6" /><circle cx="4" cy="12.5" r="1.6" /><circle cx="12" cy="6" r="1.6" /><path d="M4 5.1v5.8M12 7.6c0 2.5-3 2.6-6.6 3.9" /></>),
  spinner: () => <svg className="spin" width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true"><circle cx="8" cy="8" r="6" stroke="currentColor" strokeOpacity=".25" strokeWidth="2" /><path d="M14 8a6 6 0 0 0-6-6" stroke="currentColor" strokeWidth="2" strokeLinecap="round" /></svg>,
}
