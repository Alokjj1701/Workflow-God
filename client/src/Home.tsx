import { useEffect, useMemo, useState } from 'react'
import { SavedViewsBar } from './SavedViews'
import { SetupCard } from './admin/Setup'
import type { AppRef } from './api'
import { api, CaseSummary, InboxItem, Me } from './api'
import { go } from './App'
import { Callout, Empty, Icon, Skeleton, Status, ago, fullDate, greeting, haptic, whileLive } from './ui'

type Tab = 'mine' | 'queue' | 'others'

// The server sends at most this many open tasks for My work (its default).
const INBOX_LIMIT = 300

export default function Home({ me }: { me: Me }) {
  const [inbox, setInbox] = useState<InboxItem[] | null>(null)
  const [cases, setCases] = useState<CaseSummary[] | null>(null)
  const [moreCases, setMoreCases] = useState(true)
  const [error, setError] = useState('')
  const [starting, setStarting] = useState('')
  const [tab, setTab] = useState<Tab>('mine')
  const [appFilter, setAppFilter] = useState('')
  const [q, setQ] = useState('')
  const [status, setStatus] = useState('')
  const [children, setChildren] = useState(false)
  const [taking, setTaking] = useState('')
  const [taskQ, setTaskQ] = useState('')
  const [onlyOverdue, setOnlyOverdue] = useState(false)

  const loadInbox = () => api.inbox({ includeTaken: true }).then((items) => {
    setInbox(items)
    if (!items.some((i) => i.mine) && items.some((i) => i.canClaim)) setTab((t) => (t === 'mine' ? 'queue' : t))
  }).catch((e) => setError(e.message))
  useEffect(() => { loadInbox() }, [])
  // Coming back to the tab, or every two minutes while it's open, picks up tasks that arrived meanwhile.
  const [refresh, setRefresh] = useState(0)
  useEffect(() => {
    const again = () => { if (document.visibilityState === 'visible') { loadInbox(); setRefresh((n) => n + 1) } }
    document.addEventListener('visibilitychange', again)
    const timer = window.setInterval(again, 120_000)
    return () => { document.removeEventListener('visibilitychange', again); window.clearInterval(timer) }
  }, [])

  useEffect(() => {
    const live = { current: true }
    const t = window.setTimeout(() => {
      api.cases({ app: appFilter, q, status, children, limit: 50 }).then(whileLive(live, (c) => { setCases(c); setMoreCases(c.length === 50) })).catch(whileLive(live, (e) => setError(e.message)))
    }, q ? 250 : 0)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [appFilter, q, status, children, refresh])

  const loadMore = () => api.cases({ app: appFilter, q, status, children, limit: 50, offset: cases?.length ?? 0 })
    .then((c) => { setCases((x) => [...(x || []), ...c]); setMoreCases(c.length === 50) })
    .catch((e) => setError(e.message))

  const start = async (app: string) => {
    setStarting(app)
    try {
      const c = await api.start(app)
      haptic('success')
      const first = c.runs.find((r) => r.canWork)
      go(first ? `/runs/${first.id}` : `/cases/${c.id}`)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
      setStarting('')
    }
  }

  const take = async (i: InboxItem) => {
    setTaking(i.runId)
    try {
      await api.claim(i.runId)
      haptic('success')
      go(`/runs/${i.runId}`)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
      setTaking('')
      loadInbox()
    }
  }

  const words = taskQ.trim().toLowerCase()
  const keep = (i: InboxItem) => (!appFilter || i.appKey === appFilter) && (!onlyOverdue || i.overdue)
    && (!words || `${i.taskTitle} #${i.caseNumber} ${i.caseTitle} ${i.group || ''}`.toLowerCase().includes(words))
  const lists = useMemo(() => {
    const all = (inbox || []).filter(keep)
    return {
      mine: all.filter((i) => i.mine),
      queue: all.filter((i) => i.canClaim),
      others: all.filter((i) => !i.mine && !i.canClaim && i.claimedBy),
    }
  }, [inbox, appFilter, words, onlyOverdue])
  const shown = lists[tab]
  const overdue = (inbox || []).filter((i) => (i.mine || i.canClaim) && i.overdue).length
  const startable = me.apps.filter((a) => a.canStart)
  const firstName = me.name.split(' ')[0]

  return (
    <div className="enter">
      <section className="hero">
        <span className="eyebrow">{new Date().toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' })}</span>
        <h1 className="display">{greeting()}, <em>{firstName}</em>.</h1>
        {inbox && (
          <div className="hero-meta">
            <span><b>{lists.mine.length}</b>{lists.mine.length === 1 ? 'task is yours' : 'tasks are yours'}</span>
            <span><b>{lists.queue.length}</b>waiting in your teams' queues</span>
            {overdue > 0 && <span className="hot"><b>{overdue}</b>overdue</span>}
          </div>
        )}
      </section>
      {me.away?.now && (
        <div className="callouts" style={{ margin: '0 0 14px' }}>
          <Callout kind="info">You're out of office until {me.away.endsOn}. {me.away.delegateName} gets your tasks. <a href="#/away"><u>Change</u></a></Callout>
        </div>
      )}

      {error && <div style={{ marginBottom: 18 }}><Callout kind="error">{error}</Callout></div>}

      {me.admin && <SetupCard />}

      {startable.length > 0 && <StartCard apps={startable} starting={starting} onStart={start} />}

      {me.apps.length > 1 && me.apps.length <= 6 && (
        <div className="filter-chips" role="group" aria-label="Show work from">
          <button className={'tag chip-btn' + (!appFilter ? ' on' : '')} aria-pressed={!appFilter} onClick={() => setAppFilter('')}>All apps</button>
          {me.apps.map((a) => <button key={a.key} className={'tag chip-btn' + (appFilter === a.key ? ' on' : '')} aria-pressed={appFilter === a.key} onClick={() => setAppFilter(a.key)}>{a.name}</button>)}
        </div>
      )}
      {me.apps.length > 6 && (
        <div className="filter-chips">
          <select className="input sm" value={appFilter} onChange={(e) => setAppFilter(e.target.value)} aria-label="Show work from">
            <option value="">Work from every workflow</option>
            {[...me.apps].sort((a, b) => a.name.localeCompare(b.name)).map((a) => <option key={a.key} value={a.key}>{a.name}{a.retired ? ' (retired)' : ''}</option>)}
          </select>
        </div>
      )}

      <SavedViewsBar screen="home" current={{ app: appFilter, tab, taskQ, overdue: onlyOverdue, q, status, children }}
        onApply={(f) => {
          setAppFilter(String(f.app ?? '')); setTab((['mine', 'queue', 'others'].includes(String(f.tab)) ? f.tab : 'mine') as Tab)
          setTaskQ(String(f.taskQ ?? '')); setOnlyOverdue(f.overdue === true); setQ(String(f.q ?? '')); setStatus(String(f.status ?? '')); setChildren(f.children === true)
        }} />

      <section className="card glass">
        <div className="section-head">
          <h2 className="h">Your work</h2>
          <div className="d-pills inbox-tabs" role="tablist" aria-label="Which tasks to show">
            {([['mine', 'Yours', lists.mine.length], ['queue', 'Team queues', lists.queue.length], ['others', 'Taken by others', lists.others.length]] as const).map(([k, l, n]) => (
              <button key={k} role="tab" aria-selected={tab === k} onClick={() => setTab(k)}>{l}<span className="pill-count">{n}</span></button>
            ))}
          </div>
        </div>
        <div className="case-filters" style={{ marginBottom: 12 }}>
          <input className="input sm" type="search" maxLength={200} placeholder="Find a task, case or team" value={taskQ} onChange={(e) => setTaskQ(e.target.value)} aria-label="Find in your work" />
          <label className="toggle compact">
            <input type="checkbox" checked={onlyOverdue} onChange={(e) => setOnlyOverdue(e.target.checked)} />
            <span className="track" /><span className="small">Overdue only</span>
          </label>
        </div>
        {inbox === null ? <Skeleton rows={2} /> : shown.length === 0 && (words || onlyOverdue) ? <Empty title="Nothing matches.">Try clearing the search or the overdue filter.</Empty> : shown.length === 0 ? (
          <Empty title={tab === 'mine' ? "You're all caught up." : tab === 'queue' ? 'Nothing waiting in your queues.' : 'Nobody else is working on anything here.'}>
            {tab === 'mine' ? 'Tasks you take from a queue, or that come straight to you, land here.' : tab === 'queue' ? (me.groups.length ? `New tasks for ${me.groups.join(', ')} appear here first.` : "You're not in a team yet, so no team tasks come to you. An admin can add you to one under People.") : ''}
          </Empty>
        ) : (
          <div className="rows">
            {shown.map((i) => (
              <a key={i.runId} className="row-item" href={`#/runs/${i.runId}`}>
                <span className={'num' + (i.overdue ? ' hot' : ' live')}>{i.taskNumber ? String(i.taskNumber).padStart(2, '0') : '··'}</span>
                <span className="row-main">
                  <div className="row-title">{i.taskTitle}{i.reason === 'RETURNED' && <span className="tag warn-tag">sent back</span>}{i.reason === 'REOPENED' && <span className="tag warn-tag">reopened</span>}</div>
                  <div className="row-sub">
                    <span className="mono">#{i.caseNumber}</span> · {i.caseTitle}
                    {me.apps.length > 1 && <> · {i.appName}</>}
                    {tab === 'others' && i.claimedBy && <> · taken by {i.claimedBy}</>}
                  </div>
                </span>
                {i.dueAt && <span className={'tag due' + (i.overdue ? ' overdue' : '')} title={'Due ' + fullDate(i.dueAt)}><Icon.clock /> {i.overdue ? 'overdue' : 'due ' + ago(i.dueAt).replace(' ago', '')}</span>}
                <span className="tag">{i.group || i.assignee || 'you'}</span>
                {tab === 'queue'
                  ? <button className="btn sm primary" disabled={taking === i.runId} onClick={(e) => { e.preventDefault(); take(i) }}>{taking === i.runId ? <Icon.spinner /> : <Icon.user />} Take</button>
                  : <span className="row-time" title={fullDate(i.openedAt)}>{ago(i.openedAt)}</span>}
                <span className="arrow"><Icon.arrow /></span>
              </a>
            ))}
          </div>
        )}
        {inbox && inbox.length >= INBOX_LIMIT && (
          <p className="muted small" style={{ marginTop: 12 }}>
            Showing the first {INBOX_LIMIT} tasks: your own first, then the soonest due.{me.admin ? ' Open work lists every open task, with filters.' : ' Finish or hand on some to see the rest.'}
          </p>
        )}
      </section>

      <section className="card glass">
        <div className="section-head">
          <h2 className="h">Cases you can see</h2>
          <div className="case-filters">
            <input className="input sm" type="search" maxLength={200} placeholder="Search by title or number" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search cases" />
            <select className="input sm" value={status} onChange={(e) => setStatus(e.target.value)} aria-label="Status">
              <option value="">Any status</option>
              <option value="ACTIVE">In progress</option>
              <option value="COMPLETED">Completed</option>
              <option value="REJECTED">Rejected</option>
            </select>
            <label className="toggle compact">
              <input type="checkbox" checked={children} onChange={(e) => setChildren(e.target.checked)} />
              <span className="track" /><span className="small">Sub-cases</span>
            </label>
          </div>
        </div>
        {cases === null ? <Skeleton rows={3} /> : cases.length === 0 ? (
          <Empty title="No cases here.">{q || status || appFilter ? 'Try clearing the filters.' : startable.length ? 'Start something and it will show up here.' : 'Cases you take part in will show up here.'}</Empty>
        ) : (
          <>
            <div className="rows">
              {cases.map((c) => (
                <a key={c.id} className="row-item" href={`#/cases/${c.id}`}>
                  <span className={'num' + (c.status === 'ACTIVE' ? ' live' : '')}><Icon.layers /></span>
                  <span className="row-main">
                    <div className="row-title">{c.title}</div>
                    <div className="row-sub">
                      <span className="mono">#{c.number}</span>
                      {me.apps.length > 1 && <> · {c.appName}</>}
                      {c.parentNumber && <> · part of <span className="mono">#{c.parentNumber}</span></>}
                      {' · '}started by {c.startedBy}
                      {c.status === 'ACTIVE' && c.openTasks > 0 && <> · {c.openTasks} open {c.openTasks === 1 ? 'task' : 'tasks'}</>}
                    </div>
                  </span>
                  <Status s={c.status} />
                  <span className="row-time" title={fullDate(c.updatedAt)}>{ago(c.updatedAt)}</span>
                  <span className="arrow"><Icon.arrow /></span>
                </a>
              ))}
            </div>
            {moreCases && <div className="more-row"><button className="btn ghost" onClick={loadMore}>Show more</button></div>}
          </>
        )}
      </section>
    </div>
  )
}

const FEW = 6

// The tiles for starting a case. With many workflows: a search box, grouping by category,
// and only the first few until you ask for all of them.
function StartCard({ apps, starting, onStart }: { apps: AppRef[]; starting: string; onStart: (key: string) => void }) {
  const [q, setQ] = useState('')
  const [all, setAll] = useState(false)
  const words = q.trim().toLowerCase()
  const matching = apps.filter((a) => !words || `${a.name} ${a.description || ''} ${a.category || ''}`.toLowerCase().includes(words))
  const limited = !all && !words && matching.length > FEW + 2
  const shown = limited ? matching.slice(0, FEW) : matching
  const groups = useMemo(() => {
    const m = new Map<string, AppRef[]>()
    for (const a of shown) m.set(a.category || '', [...(m.get(a.category || '') || []), a])
    return [...m.entries()].sort(([a], [b]) => (a ? (b ? a.localeCompare(b) : -1) : b ? 1 : 0))
  }, [shown.map((a) => a.key).join()])
  return (
    <section className="card glass start-card">
      <div className="section-head">
        <h2 className="h">Start something new</h2>
        {apps.length > FEW && <input className="input sm start-search" type="search" maxLength={200} placeholder="Find a workflow" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Find a workflow to start" />}
      </div>
      {matching.length === 0 && <div className="muted small">Nothing matches “{q.trim()}”. Try another word.</div>}
      {groups.map(([cat, list]) => (
        <div key={cat} className="start-group">
          {groups.length > 1 && <h3 className="wf-group-title">{cat || 'Other'}</h3>}
          <div className="start-grid">
            {list.map((a) => (
              <button key={a.key} className="start-tile" onClick={() => onStart(a.key)} disabled={!!starting}>
                <span className="icon-well">{starting === a.key ? <Icon.spinner /> : <Icon.plus />}</span>
                <span>
                  <div className="row-title">{a.name}</div>
                  {a.description && <div className="row-sub clamp-2">{a.description}</div>}
                </span>
              </button>
            ))}
          </div>
        </div>
      ))}
      {limited && <button className="btn ghost sm" style={{ marginTop: 10 }} onClick={() => setAll(true)}>Show all {matching.length} workflows <Icon.down /></button>}
    </section>
  )
}
