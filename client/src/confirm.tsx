// A styled "are you sure?" box in place of the browser's own grey one, which looks out of place and
// can't say which button is the risky one. Call askFirst() anywhere; <ConfirmHost /> in App shows it.
import { useEffect, useRef, useState } from 'react'
import { Icon } from './ui'

export type Ask = {
  title: string
  body?: string
  /** The words on the button that goes ahead, such as "Revoke". */
  action: string
  /** True when going ahead removes something or can't be undone: the button is red and Cancel gets focus. */
  danger?: boolean
  /** Only one button, for a message to read (in place of alert). */
  okOnly?: boolean
}

type Pending = Ask & { done: (yes: boolean) => void }
let show: ((p: Pending) => void) | null = null

/** Resolves true when they go ahead, false when they cancel, press Escape or click outside. */
export function askFirst(ask: Ask): Promise<boolean> {
  if (!show) return Promise.resolve(window.confirm(ask.title + (ask.body ? '\n\n' + ask.body : '')))
  return new Promise((resolve) => show!({ ...ask, done: resolve }))
}

/** A message with one OK button. */
export function tell(title: string, body?: string): Promise<void> {
  return askFirst({ title, body, action: 'OK', okOnly: true }).then(() => undefined)
}

export function ConfirmHost() {
  const [p, setP] = useState<Pending | null>(null)
  const goRef = useRef<HTMLButtonElement>(null)
  const cancelRef = useRef<HTMLButtonElement>(null)
  const back = useRef<Element | null>(null)

  useEffect(() => {
    show = (next) => {
      back.current = document.activeElement
      setP(next)
    }
    return () => { show = null }
  }, [])

  useEffect(() => {
    if (!p) return
    ;(p.danger && !p.okOnly ? cancelRef : goRef).current?.focus()
  }, [p])

  if (!p) return null
  const close = (yes: boolean) => {
    setP(null)
    p.done(yes)
    if (back.current instanceof HTMLElement) back.current.focus()
  }
  const keys = (e: React.KeyboardEvent) => {
    if (e.key === 'Escape') { e.stopPropagation(); close(false) }
    if (e.key === 'Tab') {
      // Keep focus on the two buttons while the box is open.
      const order = [cancelRef.current, goRef.current].filter(Boolean) as HTMLElement[]
      const i = order.indexOf(document.activeElement as HTMLElement)
      e.preventDefault()
      order[(i + (e.shiftKey ? order.length - 1 : 1)) % order.length]?.focus()
    }
  }
  return (
    <div className="report-scrim" onClick={(e) => { if (e.target === e.currentTarget) close(false) }} onKeyDown={keys}>
      <section className={'modal glass d-pad confirm' + (p.danger ? ' bad' : '')} role="alertdialog" aria-modal="true" aria-labelledby="cf-h" aria-describedby={p.body ? 'cf-b' : undefined}>
        <div className="sheet-head">
          <span className="sheet-icon">{p.danger ? <Icon.trash /> : p.okOnly ? <Icon.check /> : <Icon.alert />}</span>
          <h3 className="h" id="cf-h" style={{ fontSize: 20 }}>{p.title}</h3>
        </div>
        {p.body && <p className="muted" id="cf-b">{p.body}</p>}
        <div className="sheet-actions">
          {!p.okOnly && <button ref={cancelRef} className="btn ghost" onClick={() => close(false)}>Cancel</button>}
          <button ref={goRef} className={'btn ' + (p.danger ? 'danger solid' : 'primary')} onClick={() => close(true)}>{p.action}</button>
        </div>
      </section>
    </div>
  )
}
