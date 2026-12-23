import { useEffect, useState } from 'react'
import { api, HistoryEntry } from '../api'
import { Callout, Empty, Icon, Skeleton, ago, fullDate, whileLive } from '../ui'

const PAGE = 50
const GROUPS: [string, string][] = [['', 'Everything'], ['people', 'People'], ['designs', 'Designs'], ['cases', 'Cases'], ['security', 'Sign-in and keys']]

// Who did what outside cases: people, designs, moves and reopens, passwords and keys.
// Each line is chained to the one before it, so a changed or deleted line shows here.
export default function History() {
  const [entries, setEntries] = useState<HistoryEntry[] | null>(null)
  const [intact, setIntact] = useState(true)
  const [group, setGroup] = useState('')
  const [q, setQ] = useState('')
  const [offset, setOffset] = useState(0)
  const [error, setError] = useState('')

  useEffect(() => {
    const live = { current: true }
    const t = window.setTimeout(() => {
      api.history({ group: group || undefined, q: q.trim() || undefined, offset, limit: PAGE })
        .then(whileLive(live, (r) => { setEntries(r.entries); if (offset === 0) setIntact(r.intact); setError('') }))
        .catch(whileLive(live, (e) => setError(e.message)))
    }, 200)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [group, q, offset])

  return (
    <div className="enter">
      <section className="hero">
        <div className="eyebrow">Admin</div>
        <h1 className="display">History</h1>
        <p className="lede">Who added or changed people, published designs, moved or reopened cases, and changed passwords or keys. What happens inside a case is in that case's own history.</p>
        <div className="hero-meta">
          {intact
            ? <span className="seal" title="Every entry is chained to the one before it; nothing has been changed or removed."><Icon.shield /> Verified</span>
            : <span className="seal broken"><Icon.alert /> Someone changed or removed entries</span>}
        </div>
      </section>
      <section className="card glass">
        <div className="case-filters" style={{ marginBottom: 14 }}>
          <div className="filter-chips" role="group" aria-label="Kind of change" style={{ margin: 0 }}>
            {GROUPS.map(([k, l]) => <button key={k} className={'tag chip-btn' + (group === k ? ' on' : '')} aria-pressed={group === k} onClick={() => { setGroup(k); setOffset(0) }}>{l}</button>)}
          </div>
          <input className="input sm" type="search" maxLength={200} placeholder="Search by person, app or detail" value={q} onChange={(e) => { setQ(e.target.value); setOffset(0) }} aria-label="Search history" />
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        {!entries ? <Skeleton rows={6} /> : entries.length === 0 ? <Empty title="Nothing here yet">Changes show up as admins make them.</Empty> : (
          <ul className="timeline history-list">
            {entries.map((e, i) => (
              <li key={offset + i}>
                <div className="tl-time" title={fullDate(e.at)}>{fullDate(e.at)} · {ago(e.at)}</div>
                <div className="tl-summary">
                  <b>{e.actorName}</b> · {e.label}{e.targetName && e.targetName !== e.actorName && <> · <span className="mono">{e.targetName}</span></>}
                  <span className={'tag history-tag ' + e.group}>{GROUPS.find(([k]) => k === e.group)?.[1] || e.group}</span>
                </div>
                {e.detail && <div className="tl-note">{e.detail}</div>}
              </li>
            ))}
          </ul>
        )}
        {entries && (offset > 0 || entries.length === PAGE) && (
          <div className="more-row">
            <button className="btn ghost sm" disabled={offset === 0} onClick={() => setOffset(Math.max(0, offset - PAGE))}><Icon.back /> Newer</button>
            <button className="btn ghost sm" disabled={entries.length < PAGE} onClick={() => setOffset(offset + PAGE)}>Older <Icon.arrow /></button>
          </div>
        )}
      </section>
    </div>
  )
}
