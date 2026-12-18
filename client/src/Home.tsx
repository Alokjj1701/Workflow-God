import { useEffect, useState } from 'react'
import { api, AppInfo, CaseSummary, InboxItem, Person } from './api'
import { go } from './App'
import { Callout, Empty, Icon, Skeleton, Status, ago, fullDate, greeting, haptic } from './ui'

export default function Home({ me, app }: { me?: Person; app: AppInfo | null }) {
  const [inbox, setInbox] = useState<InboxItem[] | null>(null)
  const [cases, setCases] = useState<CaseSummary[] | null>(null)
  const [error, setError] = useState('')
  const [starting, setStarting] = useState(false)

  useEffect(() => {
    api.inbox().then(setInbox).catch((e) => setError(e.message))
    api.cases().then(setCases).catch((e) => setError(e.message))
  }, [])

  const start = async () => {
    setStarting(true)
    try {
      const c = await api.start()
      haptic('success')
      const first = c.runs.find((r) => r.canWork)
      go(first ? `/runs/${first.id}` : `/cases/${c.id}`)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
      setStarting(false)
    }
  }

  const active = cases?.filter((c) => c.status === 'ACTIVE').length ?? 0
  const done = cases?.filter((c) => c.status === 'COMPLETED').length ?? 0
  const firstName = me?.name.split(' ')[0]

  return (
    <div className="enter">
      <section className="hero">
        <span className="eyebrow">{app?.name ?? 'Workflow'} · {new Date().toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' })}</span>
        <h1 className="display">
          {greeting()}{firstName ? <>, <em>{firstName}</em>.</> : '.'}
        </h1>
        {inbox && cases && (
          <div className="hero-meta">
            <span><b>{inbox.length}</b>{inbox.length === 1 ? 'task waits' : 'tasks wait'} for you</span>
            <span><b>{active}</b>{active === 1 ? 'case' : 'cases'} in motion</span>
            <span><b>{done}</b>completed</span>
          </div>
        )}
      </section>

      {error && <div style={{ marginBottom: 18 }}><Callout kind="error">{error}</Callout></div>}

      <section className="card glass">
        <div className="section-head">
          <h2 className="h">Waiting for you{inbox && inbox.length > 0 && <span className="count">{String(inbox.length).padStart(2, '0')}</span>}</h2>
          {me?.canStart && (
            <button className="btn primary" onClick={start} disabled={starting}>
              {starting ? <Icon.spinner /> : <Icon.plus />} Start a new proposal
            </button>
          )}
        </div>
        {inbox === null ? <Skeleton rows={2} /> : inbox.length === 0 ? (
          <Empty title="You're all caught up.">New tasks for {me?.groups.join(', ') || 'you'} will land here.</Empty>
        ) : (
          <div className="rows">
            {inbox.map((i) => (
              <a key={i.runId} className="row-item" href={`#/runs/${i.runId}`}>
                <span className="num live">{String(i.taskNumber).padStart(2, '0')}</span>
                <span className="row-main">
                  <div className="row-title">{i.taskTitle}</div>
                  <div className="row-sub">#{i.caseNumber} · {i.caseTitle}</div>
                </span>
                <span className="tag">{i.group}</span>
                <span className="row-time" title={fullDate(i.openedAt)}>{ago(i.openedAt)}</span>
                <span className="arrow"><Icon.arrow /></span>
              </a>
            ))}
          </div>
        )}
      </section>

      <section className="card glass">
        <div className="section-head">
          <h2 className="h">Cases you can see{cases && cases.length > 0 && <span className="count">{String(cases.length).padStart(2, '0')}</span>}</h2>
        </div>
        {cases === null ? <Skeleton rows={3} /> : cases.length === 0 ? (
          <Empty title="No cases yet.">{me?.canStart ? 'Start a proposal and it will show up here.' : 'Cases you take part in will show up here.'}</Empty>
        ) : (
          <div className="rows">
            {cases.map((c) => (
              <a key={c.id} className="row-item" href={`#/cases/${c.id}`}>
                <span className={'num' + (c.status === 'ACTIVE' ? ' live' : '')}><Icon.layers /></span>
                <span className="row-main">
                  <div className="row-title">{c.title}</div>
                  <div className="row-sub"><span className="mono">#{c.number}</span> · started by {c.startedBy}</div>
                </span>
                <Status s={c.status} />
                <span className="row-time" title={fullDate(c.updatedAt)}>{ago(c.updatedAt)}</span>
                <span className="arrow"><Icon.arrow /></span>
              </a>
            ))}
          </div>
        )}
      </section>
    </div>
  )
}
