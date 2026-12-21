import { Component, ComponentType, ReactNode, Suspense, lazy, useEffect, useRef, useState } from 'react'
import { api, whenSignedOut, Me } from './api'
import Home from './Home'
import CasePage from './CasePage'
import TaskPage from './TaskPage'
import { setCurrency } from './money'
import { ConfirmHost, tell } from './confirm'
import SetupPage from './admin/Setup'
import Welcome from './Welcome'
import AwayPage from './Away'
import { ChoosePassword, SignIn } from './Login'
import { AccountMenu, NotificationBell } from './Account'
import { BrandMark, Callout, Icon, Skeleton, ThemeSwitch, setTitleEnd, useTitle } from './ui'

// Admin screens and the designer load only when someone opens them, so people who just do tasks
// download less. After an update the old pieces are gone from the server; reloading once fetches the new ones.
function screen<P>(load: () => Promise<{ default: ComponentType<P> }>) {
  return lazy(() => load().then((m) => {
    sessionStorage.removeItem('wg-reloaded')
    return m
  }, (e) => {
    if (!sessionStorage.getItem('wg-reloaded')) {
      sessionStorage.setItem('wg-reloaded', '1')
      window.location.reload()
      return new Promise<never>(() => {})
    }
    throw e
  }))
}
const Designer = screen(() => import('./designer/Designer'))
const Users = screen(() => import('./admin/Users'))
const History = screen(() => import('./admin/History'))
const Reports = screen(() => import('./admin/Reports'))
const Work = screen(() => import('./admin/Work'))
const Tokens = screen(() => import('./admin/Tokens'))
const Workflows = screen(() => import('./admin/Workflows'))

// The tab title for screens that don't set their own (case and task pages do, once loaded).
const ADMIN_TITLES: Record<string, string> = { workflows: 'Workflows', work: 'Open work', reports: 'Reports', history: 'History', tokens: 'Connections', setup: 'Set-up' }
function screenTitle(r: string[]): string | undefined {
  if (['case', 'cases', 'task', 'runs'].includes(r[0]) && r[1]) return undefined
  if (r[0] === 'admin') return ADMIN_TITLES[r[1]] || 'People'
  if (r[0] === 'design') return 'Design'
  if (r[0] === 'away') return 'Out of office'
  if (r[0] === 'password') return 'Change password'
  return 'My work'
}

// Tiny hash router: #/ , #/cases/<id> , #/runs/<runId> , #/runs/<runId>/edit , #/design , #/admin/users
// (#/case/<id> and #/task/<runId> are the links in notification emails.)
function useRoute() {
  const [hash, setHash] = useState(window.location.hash || '#/')
  useEffect(() => {
    const on = () => {
      setHash(window.location.hash || '#/')
      window.scrollTo({ top: 0 })
    }
    window.addEventListener('hashchange', on)
    return () => window.removeEventListener('hashchange', on)
  }, [])
  return hash.slice(1).split('/').filter(Boolean)
}

export const go = (path: string) => {
  window.location.hash = path
}

export default function App() {
  const route = useRoute()
  const [me, setMe] = useState<Me | null>(null)
  const [state, setState] = useState<'loading' | 'signed-out' | 'change-password' | 'in' | 'offline'>('loading')
  const stateRef = useRef(state)
  stateRef.current = state
  const [ended, setEnded] = useState(false)
  useTitle(state !== 'in' ? (state === 'signed-out' ? 'Sign in' : null) : screenTitle(route))
  const [bump, setBump] = useState(0)

  const load = () =>
    api.me()
      .then((m) => {
        setMe(m)
        setState(m.mustChangePassword ? 'change-password' : 'in')
      })
      .catch((e) => {
        if (e.status === 401) setState('signed-out')
        else if (e.status === 403) setState('change-password')
        else setState('offline')
      })

  useEffect(() => {
    whenSignedOut((code) => {
      // Signed out by the server while working (a long break, or signed out from another device): say so.
      if (code !== 'PASSWORD_CHANGE_REQUIRED' && stateRef.current === 'in') setEnded(true)
      setState(code === 'PASSWORD_CHANGE_REQUIRED' ? 'change-password' : 'signed-out')
    })
    load()
  }, [])


  // After moving to another screen, put keyboard and screen reader focus at the start of the new page.
  const mainRef = useRef<HTMLElement>(null)
  const routeKey = route.join('/')
  const firstRoute = useRef(true)
  useEffect(() => {
    if (firstRoute.current) { firstRoute.current = false; return }
    mainRef.current?.focus({ preventScroll: true })
  }, [routeKey])

  const signedIn = (m: Me) => {
    setMe(m)
    setState(m.mustChangePassword ? 'change-password' : 'in')
    setBump((b) => b + 1)
  }

  const signOut = async (everywhere = false) => {
    stateRef.current = 'signed-out'
    await (everywhere ? api.logoutAll() : api.logout()).catch(() => {})
    setMe(null)
    setEnded(false)
    setState('signed-out')
    go('/')
  }

  if (state === 'loading') return <div className="shell"><main><div className="glass card"><Skeleton title rows={3} /></div></main></div>
  if (state === 'offline') return (
    <div className="shell"><main>
      <section className="card glass offline">
        <h1 className="h">Can't reach Workflow God right now</h1>
        <p className="muted">It may be restarting, or your connection dropped. Nothing you've sent is lost.</p>
        <button className="btn primary" onClick={() => { setState('loading'); load() }}>Try again</button>
        {location.port === '5173' && <p className="muted small">While developing: is the server running on port 8080?</p>}
      </section>
    </main></div>
  )
  if (state === 'signed-out') return <SignIn onSignedIn={(m) => { setEnded(false); signedIn(m) }} ended={ended} />
  if (state === 'change-password' || !me) return <ChoosePassword me={me} onDone={signedIn} onSignOut={signOut} />

  setCurrency(me.currency)
  setTitleEnd(me.workspace)
  const r = route[0] === 'case' ? ['cases', route[1]] : route[0] === 'task' ? ['runs', route[1]] : route
  let page
  if (r[0] === 'cases' && r[1]) page = <CasePage key={bump + r[1]} caseId={r[1]} me={me} />
  else if (r[0] === 'design') page = <Designer key={bump} me={me} onPublished={() => setBump((b) => b + 1)} />
  else if (r[0] === 'admin') page = !me.admin ? <Callout kind="info">This page is for admins. Ask one of your admins if you need something changed.</Callout>
    : r[1] === 'history' ? <History /> : r[1] === 'reports' ? <Reports me={me} /> : r[1] === 'work' ? <Work me={me} /> : r[1] === 'tokens' ? <Tokens /> : r[1] === 'workflows' ? <Workflows key={r[2] || ''} me={me} startNew={r[2] === 'new'} /> : r[1] === 'setup' ? <SetupPage me={me} onSaved={(s) => setMe({ ...me, workspace: s.workspace, currency: s.currency })} /> : <Users key={r[3] || ''} me={me} editId={r[2] === 'edit' ? r[3] : undefined} />
  else if (r[0] === 'away') page = <AwayPage me={me} onChange={setMe} />
  else if (r[0] === 'password') page = <ChoosePassword me={me} onCancel={() => go('/')} onDone={(m) => { setMe(m); go('/'); tell('Password changed', 'Anywhere else you were signed in has been signed out.') }} />
  else if (r[0] === 'runs' && r[1]) page = <TaskPage key={bump + r.join('/')} runId={r[1]} edit={r[2] === 'edit'} />
  else page = <Home key={bump} me={me} />

  return (
    <div className="shell">
      <a className="skip-link" href="#main" onClick={(e) => { e.preventDefault(); mainRef.current?.focus() }}>Skip to main content</a>
      <header className="topbar glass">
        <a className="brand" href="#/" aria-label="Home">
          <BrandMark />
          <span className="brand-name">{me.workspace || 'Workflow God'}</span>
        </a>
        <nav className={"topbar-right" + (me.admin ? " many" : "")} aria-label="Main">
          <span className="nav-links">
          <NavLink on={!r[0]} href="#/" icon={<Icon.list />} label="My work" />
          {me.admin && (
            <>
              <NavLink on={r[0] === 'admin' && r[1] === 'workflows'} href="#/admin/workflows" icon={<Icon.flow />} label="Workflows" />
              <NavLink on={r[0] === 'admin' && !['history', 'reports', 'work', 'tokens', 'workflows', 'setup'].includes(r[1])} href="#/admin/users" icon={<Icon.users />} label="People" />
              <NavLink on={r[0] === 'admin' && r[1] === 'work'} href="#/admin/work" icon={<Icon.flag />} label="Open work" />
              <NavLink on={r[0] === 'admin' && r[1] === 'reports'} href="#/admin/reports" icon={<Icon.layers />} label="Reports" />
              <NavLink on={r[0] === 'admin' && r[1] === 'history'} href="#/admin/history" icon={<Icon.clock />} label="History" />
              <NavLink on={r[0] === 'admin' && r[1] === 'tokens'} href="#/admin/tokens" icon={<Icon.link />} label="Connections" />
              <NavLink on={r[0] === 'design'} href="#/design" icon={<Icon.pen />} label="Design" />
            </>
          )}
          </span>
          <NotificationBell />
          <ThemeSwitch />
          <AccountMenu me={me} onChange={setMe} onSignOut={signOut} />
        </nav>
      </header>
      <main id="main" tabIndex={-1} ref={mainRef}>
        <ScreenFailed key={r.join('/')}>
          <Suspense fallback={<div className="glass card"><Skeleton title rows={3} /></div>}>{page}</Suspense>
        </ScreenFailed>
      </main>
      {!me.welcomed && <Welcome me={me} onDone={setMe} />}
      <ConfirmHost />
    </div>
  )
}

function NavLink({ on, href, icon, label }: { on: boolean; href: string; icon: JSX.Element; label: string }) {
  return <a className={"nav-link" + (on ? " on" : "")} href={href} aria-current={on ? "page" : undefined} aria-label={label} title={label}>{icon} <span>{label}</span></a>
}

// If a screen can't load (the connection dropped while it was downloading), say so in place
// of a blank page. Moving to another screen clears it.
class ScreenFailed extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() {
    return { failed: true }
  }
  render() {
    if (!this.state.failed) return this.props.children
    return (
      <section className="card glass offline">
        <h1 className="h">This screen didn't load</h1>
        <p className="muted">Your connection may have dropped, or Workflow God was just updated. Nothing you've sent is lost.</p>
        <button className="btn primary" onClick={() => window.location.reload()}>Reload</button>
      </section>
    )
  }
}
