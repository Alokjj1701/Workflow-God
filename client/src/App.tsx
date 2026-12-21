import { useEffect, useState } from 'react'
import { api, whenSignedOut, Me } from './api'
import Home from './Home'
import CasePage from './CasePage'
import TaskPage from './TaskPage'
import Designer from './designer/Designer'
import Users from './admin/Users'
import History from './admin/History'
import Reports from './admin/Reports'
import Work from './admin/Work'
import Tokens from './admin/Tokens'
import AwayPage from './Away'
import { ChoosePassword, SignIn } from './Login'
import { AccountMenu, NotificationBell } from './Account'
import { BrandMark, Callout, Icon, Skeleton, ThemeSwitch } from './ui'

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
    whenSignedOut((code) => setState(code === 'PASSWORD_CHANGE_REQUIRED' ? 'change-password' : 'signed-out'))
    load()
  }, [])

  useEffect(() => {
    document.title = 'Workflow God'
  }, [])

  const signedIn = (m: Me) => {
    setMe(m)
    setState(m.mustChangePassword ? 'change-password' : 'in')
    setBump((b) => b + 1)
  }

  const signOut = async (everywhere = false) => {
    await (everywhere ? api.logoutAll() : api.logout()).catch(() => {})
    setMe(null)
    setState('signed-out')
    go('/')
  }

  if (state === 'loading') return <div className="shell"><main><div className="glass card"><Skeleton title rows={3} /></div></main></div>
  if (state === 'offline') return <div className="shell"><main><Callout kind="error">Cannot reach the server. Is it running on port 8080?</Callout></main></div>
  if (state === 'signed-out') return <SignIn onSignedIn={signedIn} />
  if (state === 'change-password' || !me) return <ChoosePassword me={me} onDone={signedIn} onSignOut={signOut} />

  const r = route[0] === 'case' ? ['cases', route[1]] : route[0] === 'task' ? ['runs', route[1]] : route
  let page
  if (r[0] === 'cases' && r[1]) page = <CasePage key={bump + r[1]} caseId={r[1]} me={me} />
  else if (r[0] === 'design') page = <Designer key={bump} me={me} onPublished={() => setBump((b) => b + 1)} />
  else if (r[0] === 'admin') page = !me.admin ? <Callout kind="error">Only admins can look after people.</Callout>
    : r[1] === 'history' ? <History /> : r[1] === 'reports' ? <Reports me={me} /> : r[1] === 'work' ? <Work me={me} /> : r[1] === 'tokens' ? <Tokens /> : <Users me={me} />
  else if (r[0] === 'away') page = <AwayPage me={me} onChange={setMe} />
  else if (r[0] === 'runs' && r[1]) page = <TaskPage key={bump + r.join('/')} runId={r[1]} edit={r[2] === 'edit'} />
  else page = <Home key={bump} me={me} />

  return (
    <div className="shell">
      <header className="topbar glass">
        <a className="brand" href="#/" aria-label="Home">
          <BrandMark />
          <span className="brand-name">Workflow God</span>
        </a>
        <div className="topbar-right">
          <a className={'nav-link' + (!r[0] ? ' on' : '')} href="#/"><Icon.list /> <span>My work</span></a>
          {me.admin && (
            <>
              <a className={'nav-link' + (r[0] === 'admin' && !['history', 'reports', 'work', 'tokens'].includes(r[1]) ? ' on' : '')} href="#/admin/users"><Icon.users /> <span>Users</span></a>
              <a className={'nav-link' + (r[0] === 'admin' && r[1] === 'work' ? ' on' : '')} href="#/admin/work"><Icon.list /> <span>Open work</span></a>
              <a className={'nav-link' + (r[0] === 'admin' && r[1] === 'reports' ? ' on' : '')} href="#/admin/reports"><Icon.layers /> <span>Reports</span></a>
              <a className={'nav-link' + (r[0] === 'admin' && r[1] === 'history' ? ' on' : '')} href="#/admin/history"><Icon.clock /> <span>History</span></a>
              <a className={'nav-link' + (r[0] === 'admin' && r[1] === 'tokens' ? ' on' : '')} href="#/admin/tokens"><Icon.lock /> <span>Tokens</span></a>
              <a className={'nav-link' + (r[0] === 'design' ? ' on' : '')} href="#/design"><Icon.flow /> <span>Design</span></a>
            </>
          )}
          <NotificationBell />
          <ThemeSwitch />
          <AccountMenu me={me} onChange={setMe} onSignOut={signOut} />
        </div>
      </header>
      <main>{page}</main>
    </div>
  )
}
