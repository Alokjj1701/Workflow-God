import { useEffect, useState } from 'react'
import { api, getUser, setUser, AppInfo, Person } from './api'
import Home from './Home'
import CasePage from './CasePage'
import TaskPage from './TaskPage'

// Tiny hash router: #/ , #/cases/<id> , #/runs/<runId> , #/runs/<runId>/edit
function useRoute() {
  const [hash, setHash] = useState(window.location.hash || '#/')
  useEffect(() => {
    const on = () => setHash(window.location.hash || '#/')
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

  useEffect(() => {
    Promise.all([api.people(), api.app()])
      .then(([p, a]) => {
        setPeople(p)
        setApp(a)
      })
      .catch(() => setError('Cannot reach the server. Is it running on port 8080?'))
  }, [])

  const me = people.find((p) => p.id === user)
  const switchUser = (id: string) => {
    setUser(id)
    setUserState(id)
    go('/')
  }

  let page
  if (route[0] === 'cases' && route[1]) page = <CasePage key={user + route[1]} caseId={route[1]} me={me} />
  else if (route[0] === 'runs' && route[1]) page = <TaskPage key={user + route.join('/')} runId={route[1]} edit={route[2] === 'edit'} />
  else page = <Home key={user} me={me} />

  return (
    <div className="shell">
      <header>
        <a className="brand" href="#/">
          {app ? app.name : 'Workflow God'}
          {app && <span className="muted"> · design version {app.version}</span>}
        </a>
        <label className="who">
          Working as{' '}
          <select value={user} onChange={(e) => switchUser(e.target.value)}>
            {people.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name} ({p.groups.join(', ')})
              </option>
            ))}
          </select>
        </label>
      </header>
      {error ? <p className="error">{error}</p> : <main>{page}</main>}
    </div>
  )
}
