import { useEffect, useState } from 'react'
import { api, when, statusWord, CaseSummary, InboxItem, Person } from './api'
import { go } from './App'

export default function Home({ me }: { me?: Person }) {
  const [inbox, setInbox] = useState<InboxItem[] | null>(null)
  const [cases, setCases] = useState<CaseSummary[] | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    api.inbox().then(setInbox).catch((e) => setError(e.message))
    api.cases().then(setCases).catch((e) => setError(e.message))
  }, [])

  const start = async () => {
    try {
      const c = await api.start()
      const first = c.runs.find((r) => r.canWork)
      go(first ? `/runs/${first.id}` : `/cases/${c.id}`)
    } catch (e) {
      setError((e as Error).message)
    }
  }

  return (
    <>
      {error && <p className="error">{error}</p>}
      <section className="card">
        <div className="row">
          <h2>Waiting for you</h2>
          {me?.canStart && <button className="primary" onClick={start}>Start a new proposal</button>}
        </div>
        {inbox === null ? <p className="muted">Loading…</p> : inbox.length === 0 ? <p className="muted">Nothing is waiting for you.</p> : (
          <table>
            <thead><tr><th>Task</th><th>Case</th><th>For</th><th>Since</th></tr></thead>
            <tbody>
              {inbox.map((i) => (
                <tr key={i.runId} className="link" onClick={() => go(`/runs/${i.runId}`)}>
                  <td>{i.taskNumber}. {i.taskTitle}</td>
                  <td>#{i.caseNumber} {i.caseTitle}</td>
                  <td>{i.group}</td>
                  <td>{when(i.openedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
      <section className="card">
        <h2>Cases you can see</h2>
        {cases === null ? <p className="muted">Loading…</p> : cases.length === 0 ? <p className="muted">No cases yet.</p> : (
          <table>
            <thead><tr><th>Case</th><th>Status</th><th>Started by</th><th>Last change</th></tr></thead>
            <tbody>
              {cases.map((c) => (
                <tr key={c.id} className="link" onClick={() => go(`/cases/${c.id}`)}>
                  <td>#{c.number} {c.title}</td>
                  <td><span className={'pill ' + c.status.toLowerCase()}>{statusWord(c.status)}</span></td>
                  <td>{c.startedBy}</td>
                  <td>{when(c.updatedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
    </>
  )
}
