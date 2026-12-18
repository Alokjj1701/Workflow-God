import { useEffect, useState } from 'react'
import { api, getUser, setUser, AppInfo, Person } from './api'
import Home from './Home'
import CasePage from './CasePage'
import TaskPage from './TaskPage'
import Designer from './designer/Designer'
import { BrandMark, Callout, Icon, PersonSwitcher, ThemeSwitch, haptic } from './ui'

// Tiny hash router: #/ , #/cases/<id> , #/runs/<runId> , #/runs/<runId>/edit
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
  const [people, setPeople] = useState<Person[]>([])
  const [app, setApp] = useState<AppInfo | null>(null)
  const [user, setUserState] = useState(getUser())
  const [error, setError] = useState('')

  const refresh = () =>
    Promise.all([api.people(), api.app()])
      .then(([p, a]) => {
        setPeople(p)
        setApp(a)
      })
      .catch(() => setError('Cannot reach the server. Is it running on port 8080?'))
  useEffect(() => { refresh() }, [])

  useEffect(() => {
    document.title = app ? `${app.name} · Workflow God` : 'Workflow God'
  }, [app])

  const me = people.find((p) => p.id === user)
  const switchUser = (id: string) => {
    haptic('success')
    setUser(id)
    setUserState(id)
    if (window.location.hash !== '#/design' || !people.find((p) => p.id === id)?.admin) go('/')
  }

  let page
  if (route[0] === 'cases' && route[1]) page = <CasePage key={user + route[1]} caseId={route[1]} me={me} />
  else if (route[0] === 'design') page = <Designer key={user} me={me} onPublished={refresh} />
  else if (route[0] === 'runs' && route[1]) page = <TaskPage key={user + route.join('/')} runId={route[1]} edit={route[2] === 'edit'} />
  else page = <Home key={user} me={me} app={app} />

  return (
    <div className="shell">
      <header className="topbar glass">
        <a className="brand" href="#/" aria-label="Home">
          <BrandMark />
          <span className="brand-name">{app ? app.name : 'Workflow God'}</span>
          {app && <span className="chip" title={`Design version ${app.version}`}>v{app.version}</span>}
        </a>
        <div className="topbar-right">
          {me?.admin && (
            <a className={'nav-link' + (route[0] === 'design' ? ' on' : '')} href="#/design"><Icon.flow /> <span>Design</span></a>
          )}
          <ThemeSwitch />
          <PersonSwitcher people={people} value={user} onChange={switchUser} />
        </div>
      </header>
      <main>{error ? <Callout kind="error">{error}</Callout> : page}</main>
    </div>
  )
}
