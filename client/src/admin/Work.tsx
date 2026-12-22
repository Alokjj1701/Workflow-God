import { useEffect, useState } from 'react'
import { api, GroupInfo, Me, WorkItem } from '../api'
import { Callout, Empty, Icon, Skeleton, ago, fullDate, haptic, whileLive } from '../ui'
import { SavedViewsBar } from '../SavedViews'

const PAGE = 100

// Every open task in running cases, for moving work when someone is off or a team is behind.
// Pick tasks, then give them to one person or put them back in their team's queue.
export default function Work({ me }: { me: Me }) {
  const [app, setApp] = useState('')
  const [group, setGroup] = useState('')
  const [q, setQ] = useState('')
  const [overdue, setOverdue] = useState(false)
  const [unheld, setUnheld] = useState(false)
  const [offset, setOffset] = useState(0)
  const [items, setItems] = useState<WorkItem[] | null>(null)
  const [total, setTotal] = useState(0)
  const [groups, setGroups] = useState<GroupInfo[]>([])
  const [picked, setPicked] = useState<Set<string>>(new Set())
  const [error, setError] = useState('')
  const [result, setResult] = useState('')
  const [bump, setBump] = useState(0)

  useEffect(() => { api.groups().then(setGroups).catch(() => setGroups([])) }, [])
  useEffect(() => {
    const live = { current: true }
    const t = window.setTimeout(() => {
      api.work({ app: app || undefined, group: group || undefined, q: q.trim() || undefined, overdue, unheld, offset, limit: PAGE })
        .then(whileLive(live, (r) => { setItems(r.items); setTotal(r.total); setError('') }))
        .catch(whileLive(live, (e) => setError(e.message)))
    }, 200)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [app, group, q, overdue, unheld, offset, bump])

  const filter = <T,>(set: (v: T) => void) => (v: T) => { set(v); setOffset(0); setPicked(new Set()) }
  const all = !!items && items.length > 0 && items.every((i) => picked.has(i.runId))
  const toggle = (id: string) => setPicked((p) => { const n = new Set(p); if (n.has(id)) n.delete(id); else n.add(id); return n })

  return (
    <div className="enter">
      <section className="hero">
        <div className="eyebrow">Admin</div>
        <h1 className="display">Open work</h1>
        <p className="lede">Every task waiting in a running case. Pick tasks to give them to one person, or put them back in their team's queue so anyone in the team can take them.</p>
        <div className="hero-meta"><span>{total} open {total === 1 ? 'task' : 'tasks'} match</span></div>
      </section>
      {me.apps.length > 1 && (
        <div className="filter-chips" role="group" aria-label="App">
          <button className={'tag chip-btn' + (app === '' ? ' on' : '')} aria-pressed={app === ''} onClick={() => filter(setApp)('')}>All apps</button>
          {me.apps.map((a) => <button key={a.key} className={'tag chip-btn' + (app === a.key ? ' on' : '')} aria-pressed={app === a.key} onClick={() => filter(setApp)(a.key)}>{a.name}</button>)}
        </div>
      )}
      <SavedViewsBar screen="work" current={{ app, group, q, overdue, unheld }}
        onApply={(f) => {
          setApp(String(f.app ?? '')); setGroup(String(f.group ?? '')); setQ(String(f.q ?? '')); setOverdue(f.overdue === true); setUnheld(f.unheld === true)
          setOffset(0); setPicked(new Set())
        }} />
      <section className="card glass">
        <div className="case-filters" style={{ marginBottom: 14 }}>
          <input className="input sm" type="search" maxLength={200} placeholder="Case title or number" value={q} onChange={(e) => filter(setQ)(e.target.value)} aria-label="Search cases" />
          <select className="input sm" value={group} onChange={(e) => filter(setGroup)(e.target.value)} aria-label="Team">
            <option value="">Every team</option>
            {groups.map((g) => <option key={g.name} value={g.name}>{g.name}</option>)}
          </select>
          <label className="toggle"><input type="checkbox" checked={overdue} onChange={(e) => filter(setOverdue)(e.target.checked)} /><span className="track" /><span>Overdue only</span></label>
          <label className="toggle"><input type="checkbox" checked={unheld} onChange={(e) => filter(setUnheld)(e.target.checked)} /><span className="track" /><span>Not taken yet</span></label>
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        {result && <Callout kind="info">{result}</Callout>}
        {picked.size > 0 && (
          <BulkBar count={picked.size} onDone={(text) => { setResult(text); setPicked(new Set()); setBump((b) => b + 1) }} ids={[...picked]} />
        )}
        {!items ? <Skeleton rows={6} /> : items.length === 0 ? <Empty title="No open tasks match">Try fewer filters.</Empty> : (
          <div className="grid-scroll"><table className="grid read report-table work-table">
            <caption className="sr-only">Open tasks. Tick tasks to move them.</caption>
            <thead><tr>
              <th scope="col" className="pick-col"><input type="checkbox" checked={all} aria-label={all ? 'Untick every task on this page' : 'Tick every task on this page'}
                onChange={() => setPicked(all ? new Set() : new Set(items.map((i) => i.runId)))} /></th>
              <th scope="col">Task</th><th scope="col">Case</th><th scope="col">Team</th><th scope="col">With</th><th scope="col">Due</th>
            </tr></thead>
            <tbody>{items.map((i) => (
              <tr key={i.runId} className={picked.has(i.runId) ? 'picked' : ''}>
                <td className="pick-col"><input type="checkbox" checked={picked.has(i.runId)} onChange={() => toggle(i.runId)}
                  aria-label={`Pick ${i.taskTitle} on case ${i.caseNumber}`} /></td>
                <td>{i.taskNumber !== null && <span className="mono muted">{String(i.taskNumber).padStart(2, '0')} </span>}{i.taskTitle}</td>
                <td><a href={`#/cases/${i.caseId}`}><span className="mono muted">#{i.caseNumber}</span> {i.caseTitle}</a>{i.subCase && <span className="muted"> · part of a bigger case</span>}</td>
                <td>{i.group || <span className="muted">–</span>}</td>
                <td>{i.holder || <span className="muted">Not taken</span>}</td>
                <td className={i.overdue ? 'hot' : ''} title={i.dueAt ? fullDate(i.dueAt) : undefined}>
                  {i.dueAt ? (i.overdue ? <><Icon.alert /> {ago(i.dueAt)}</> : fullDate(i.dueAt)) : <span className="muted">No due time</span>}
                </td>
              </tr>))}</tbody>
          </table></div>
        )}
        {items && (offset > 0 || offset + items.length < total) && (
          <div className="more-row">
            <button className="btn ghost sm" disabled={offset === 0} onClick={() => { setOffset(Math.max(0, offset - PAGE)); setPicked(new Set()) }}><Icon.back /> Earlier</button>
            <button className="btn ghost sm" disabled={offset + items.length >= total} onClick={() => { setOffset(offset + PAGE); setPicked(new Set()) }}>Later <Icon.arrow /></button>
          </div>
        )}
      </section>
    </div>
  )
}

function BulkBar({ ids, count, onDone }: { ids: string[]; count: number; onDone: (text: string) => void }) {
  const [to, setTo] = useState('')
  const [note, setNote] = useState('')
  const [matches, setMatches] = useState<{ id: string; name: string }[]>([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    if (to.trim().length < 2) { setMatches([]); return }
    const live = { current: true }
    const t = window.setTimeout(() => {
      api.users({ q: to.trim(), active: true, limit: 6 }).then(whileLive(live, (r) => setMatches(r.people))).catch(whileLive(live, () => setMatches([])))
    }, 250)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [to])

  const run = async (who: string | null) => {
    setBusy(true)
    setError('')
    try {
      const r = await api.reassign(ids, who, note)
      haptic(r.skipped.length ? 'warn' : 'success')
      const moved = who ? `Gave ${r.done} ${r.done === 1 ? 'task' : 'tasks'} to ${matches.find((m) => m.id === who)?.name || who}.`
        : `Put ${r.done} ${r.done === 1 ? 'task' : 'tasks'} back in their team's queue.`
      const left = r.skipped.length ? ` ${r.skipped.length} stayed where they were: ${[...new Set(r.skipped.map((s) => s.reason.toLowerCase()))].join('; ')}.` : ''
      onDone(moved + left)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="bulk-bar glass" role="region" aria-label="Move picked tasks">
      <div className="bulk-count"><b>{count}</b> {count === 1 ? 'task' : 'tasks'} picked{count > 200 && <span className="field-error"> · pick 200 or fewer</span>}</div>
      <div className="bulk-fields">
        <input className="input sm" placeholder="Give to: name or login" value={to} onChange={(e) => setTo(e.target.value)} aria-label="Person to give the tasks to" />
        <input className="input sm" placeholder="Note for them (optional)" value={note} onChange={(e) => setNote(e.target.value)} aria-label="Note" />
      </div>
      {matches.length > 0 && (
        <div className="assign-matches">
          {matches.map((m) => <button key={m.id} type="button" className={'chip-btn' + (to === m.id ? ' on' : '')} aria-pressed={to === m.id} onClick={() => setTo(m.id)}>{m.name} <span className="mono muted">{m.id}</span></button>)}
        </div>
      )}
      {error && <div className="field-error" role="alert"><Icon.alert />{error}</div>}
      <div className="sheet-actions">
        <button className="btn ghost sm" disabled={busy || count > 200} onClick={() => run(null)}><Icon.undo /> Back to team queue</button>
        <button className="btn primary sm" disabled={busy || !to.trim() || count > 200} onClick={() => run(to.trim())}>{busy ? <Icon.spinner /> : <Icon.user />} Give to this person</button>
      </div>
    </div>
  )
}
