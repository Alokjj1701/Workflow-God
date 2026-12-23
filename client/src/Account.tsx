import { useEffect, useRef, useState } from 'react'
import { api, Me, Notice } from './api'
import { go } from './App'
import { Avatar, Icon, ago, fullDate, haptic, setTitleCount } from './ui'
import { askFirst } from './confirm'

function useClickAway(open: boolean, close: () => void) {
  const ref = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (!open) return
    const away = (e: PointerEvent) => { if (!ref.current?.contains(e.target as Node)) close() }
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') close() }
    document.addEventListener('pointerdown', away)
    document.addEventListener('keydown', key)
    return () => { document.removeEventListener('pointerdown', away); document.removeEventListener('keydown', key) }
  }, [open])
  return ref
}

/** Who is signed in: their groups, email preference, password and signing out. */
export function AccountMenu({ me, onChange, onSignOut }: { me: Me; onChange: (m: Me) => void; onSignOut: (everywhere?: boolean) => void }) {
  const [open, setOpen] = useState(false)
  const ref = useClickAway(open, () => setOpen(false))
  // Only offered where people sign in with a Workflow God password, not only with a company account.
  const [passwords, setPasswords] = useState(false)
  useEffect(() => { api.authOptions().then((o) => setPasswords(o.passwordLogin)).catch(() => {}) }, [])
  const toggleEmail = async () => {
    try {
      onChange(await api.preferences(!me.emailNotifications))
      haptic('success')
    } catch {
      haptic('warn')
    }
  }
  return (
    <div className={'switcher' + (open ? ' open' : '')} ref={ref}>
      <button className="switcher-btn" aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen(!open)}>
        <Avatar name={me.name} index={me.id.length * 7} />
        <span className="who-text">
          <span className="who-name">{me.name}</span>
          <span className="who-role">{me.admin ? 'Admin' : me.groups.slice(0, 2).join(', ') || 'No groups yet'}</span>
        </span>
        <Icon.chevron />
      </button>
      {open && (
        <div className="menu glass account-menu" role="menu">
          <div className="menu-label">Signed in as <span className="mono">{me.id}</span>{me.test && <span className="tag test-tag">test user</span>}</div>
          {me.groups.length > 0 && (
            <div className="account-groups">{me.groups.map((g) => <span key={g} className="tag">{g}</span>)}</div>
          )}
          <label className="toggle account-toggle">
            <input type="checkbox" checked={me.emailNotifications} onChange={toggleEmail} disabled={!me.email} />
            <span className="track" />
            <span>Email me about new tasks{!me.email && <span className="muted small"> (no email address on file)</span>}</span>
          </label>
          {passwords && (
            <button className="menu-item" role="menuitem" onClick={() => { setOpen(false); go('/password') }}>
              <span className="icon-well sm"><Icon.lock /></span>
              <span><div className="who-name">Change password</div><div className="who-role">Signs you out everywhere else</div></span>
            </button>
          )}
          <button className="menu-item" role="menuitem" onClick={() => { setOpen(false); go('/away') }}>
            <span className="icon-well sm"><Icon.clock /></span>
            <span><div className="who-name">Out of office</div><div className="who-role">{me.away ? `${me.away.now ? 'Away' : 'Away from ' + me.away.startsOn} until ${me.away.endsOn}` : 'Hand your tasks to someone while you are away'}</div></span>
          </button>
          {me.admin && (
            <button className="menu-item" role="menuitem" onClick={() => { setOpen(false); go('/admin/setup') }}>
              <span className="icon-well sm"><Icon.check /></span>
              <span><div className="who-name">Set-up checklist</div><div className="who-role">The steps to get your team working</div></span>
            </button>
          )}
          <button className="menu-item" role="menuitem" onClick={() => { setOpen(false); api.welcome(false).then(onChange).catch(() => {}) }}>
            <span className="icon-well sm"><Icon.play /></span>
            <span><div className="who-name">Show the tour again</div><div className="who-role">A quick look at what's where</div></span>
          </button>
          <button className="menu-item" role="menuitem" onClick={() => { setOpen(false); onSignOut() }}>
            <span className="icon-well sm"><Icon.back /></span><span><div className="who-name">Sign out</div></span>
          </button>
          <button className="menu-item" role="menuitem" onClick={async () => {
            setOpen(false)
            if (await askFirst({ title: 'Sign out everywhere?', body: 'Every device and browser signed in as you is signed out, this one included.', action: 'Sign out everywhere' })) onSignOut(true)
          }}>
            <span className="icon-well sm"><Icon.lock /></span><span><div className="who-name">Sign out everywhere</div><div className="who-role">For a lost phone or a shared computer</div></span>
          </button>
        </div>
      )}
    </div>
  )
}

const KIND_ICON: Record<string, () => JSX.Element> = {
  assigned: Icon.flag, mentioned: Icon.user, escalated: Icon.alert, returned: Icon.undo, reopened: Icon.undo, overdue: Icon.clock, completed: Icon.check, rejected: Icon.x,
}

/** The bell: unread notifications, refreshed every 30 seconds. */
export function NotificationBell() {
  const [open, setOpen] = useState(false)
  const [items, setItems] = useState<Notice[] | null>(null)
  const [unread, setUnread] = useState(0)
  const ref = useClickAway(open, () => setOpen(false))

  const refresh = () => api.counts().then((c) => setUnread(c.unreadNotifications)).catch(() => {})
  useEffect(() => { setTitleCount(unread) }, [unread])
  useEffect(() => () => setTitleCount(0), [])
  useEffect(() => {
    refresh()
    // Only while the tab is in view, and at once when it comes back, so hidden tabs don't keep asking.
    const tick = () => { if (document.visibilityState === 'visible') refresh() }
    const t = window.setInterval(tick, 30_000)
    document.addEventListener('visibilitychange', tick)
    return () => { window.clearInterval(t); document.removeEventListener('visibilitychange', tick) }
  }, [])
  useEffect(() => {
    if (open) api.notifications().then(setItems).catch(() => setItems([]))
  }, [open])

  const openOne = async (n: Notice) => {
    setOpen(false)
    if (!n.readAt) await api.readNotice(n.id).catch(() => {})
    refresh()
    go(n.runId ? `/runs/${n.runId}` : n.caseId ? `/cases/${n.caseId}` : '/')
  }
  const readAll = async () => {
    try {
      await api.readAllNotices()
    } catch {
      haptic('warn')
      return
    }
    setItems((xs) => xs?.map((x) => ({ ...x, readAt: x.readAt || new Date().toISOString() })) ?? null)
    setUnread(0)
    haptic('success')
  }

  return (
    <div className={'bell-wrap' + (open ? ' open' : '')} ref={ref}>
      <button className="bell" aria-label={unread ? `${unread} unread notifications` : 'Notifications'} aria-expanded={open} onClick={() => setOpen(!open)}>
        <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M4 6.5a4 4 0 0 1 8 0c0 3.2 1.3 4.3 1.3 4.3H2.7S4 9.7 4 6.5zM6.6 13.2a1.5 1.5 0 0 0 2.8 0" />
        </svg>
        {unread > 0 && <span className="bell-badge">{unread > 99 ? '99+' : unread}</span>}
      </button>
      {open && (
        <div className="menu glass notice-panel" role="dialog" aria-label="Notifications">
          <div className="notice-head">
            <span className="menu-label" style={{ padding: 0 }}>Notifications</span>
            {unread > 0 && <button className="btn ghost sm" onClick={readAll}><Icon.check /> Mark all read</button>}
          </div>
          {items === null ? <div className="muted small notice-empty"><Icon.spinner /> Loading…</div>
            : items.length === 0 ? <div className="muted small notice-empty">Nothing yet. New tasks, send-backs and overdue reminders show up here.</div>
              : (
                <div className="notice-list">
                  {items.map((n) => {
                    const I = KIND_ICON[n.kind] || Icon.flag
                    return (
                      <button key={n.id} className={'notice' + (n.readAt ? '' : ' unread') + ' ' + n.kind} onClick={() => openOne(n)}>
                        <span className="notice-icon"><I /></span>
                        <span className="notice-main">
                          <span className="notice-title">{n.title}</span>
                          {n.body && <span className="notice-body">{n.body.split('\n')[0]}</span>}
                        </span>
                        <span className="notice-time" title={fullDate(n.createdAt)}>{ago(n.createdAt)}</span>
                      </button>
                    )
                  })}
                </div>
              )}
        </div>
      )}
    </div>
  )
}
