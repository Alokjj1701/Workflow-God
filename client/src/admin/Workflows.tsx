import { useEffect, useMemo, useState } from 'react'
import { api, Me, WorkflowSummary } from '../api'
import { Callout, Empty, Icon, Skeleton, ago, fullDate, haptic, whileLive } from '../ui'
import NewWorkflow from '../designer/NewWorkflow'

const NONE = '\u0000none'

// Every workflow in one place: what it's for, who looks after it, how busy it is and what's being changed.
// Admins open one in the designer, pause new cases, or file it under a category so a long list stays easy to scan.
export default function Workflows({ me, startNew }: { me: Me; startNew?: boolean }) {
  const [list, setList] = useState<WorkflowSummary[] | null>(null)
  const [error, setError] = useState('')
  const [q, setQ] = useState('')
  const [category, setCategory] = useState('')
  const [onlyPaused, setOnlyPaused] = useState(false)
  const [showRetired, setShowRetired] = useState(false)
  const [editing, setEditing] = useState<WorkflowSummary | null>(null)
  const [making, setMaking] = useState(!!startNew)
  const [opening, setOpening] = useState('')

  useEffect(() => { api.workflows().then(setList).catch((e) => setError(e.message)) }, [])

  const categories = useMemo(() => [...new Set((list || []).map((w) => w.category).filter((c): c is string => !!c))].sort((a, b) => a.localeCompare(b)), [list])
  const words = q.trim().toLowerCase()
  const retiredCount = (list || []).filter((w) => w.retired).length
  const shown = (list || []).filter((w) =>
    (showRetired || !w.retired)
    && (!category || (category === NONE ? !w.category : w.category === category))
    && (!onlyPaused || w.paused)
    && (!words || `${w.name} ${w.description || ''} ${w.category || ''} ${w.owner || ''}`.toLowerCase().includes(words)))
  const groups = useMemo(() => {
    const m = new Map<string, WorkflowSummary[]>()
    for (const w of shown) {
      const k = w.category || ''
      m.set(k, [...(m.get(k) || []), w])
    }
    return [...m.entries()]
  }, [shown])
  const live = (list || []).filter((w) => !w.retired)
  const totals = live.reduce((t, w) => ({ running: t.running + w.running, paused: t.paused + (w.paused ? 1 : 0), drafts: t.drafts + (w.draftsBy.length ? 1 : 0) }),
    { running: 0, paused: 0, drafts: 0 })

  // One file with the whole workflow, to bring into another Workflow God with New workflow.
  const download = async (key: string) => {
    try {
      const f = await api.exportWorkflow(key)
      const blob = new Blob([JSON.stringify(f, null, 2)], { type: 'application/json' })
      const a = document.createElement('a')
      a.href = URL.createObjectURL(blob)
      a.download = f.key.replace(/_/g, '-') + '.workflow.json'
      a.click()
      window.setTimeout(() => URL.revokeObjectURL(a.href), 1000)
    } catch (e) {
      setError((e as Error).message)
    }
  }

  const openInDesigner = async (key: string) => {
    setOpening(key)
    try {
      await api.selectDesignApp(key)
      window.location.hash = '#/design'
    } catch (e) {
      setError((e as Error).message)
      setOpening('')
    }
  }

  return (
    <div className="enter">
      <section className="hero">
        <div className="eyebrow">Admin</div>
        <h1 className="display">Workflows</h1>
        <p className="lede">Every workflow people can start. Open one to change its steps and questions, pause new cases while you fix something, or give it a category and an owner so everyone knows who looks after it.</p>
        {list && (
          <div className="hero-meta">
            <span><b>{live.length}</b>{live.length === 1 ? 'workflow' : 'workflows'}</span>
            <span><b>{totals.running}</b>cases running</span>
            {totals.paused > 0 && <span className="hot"><b>{totals.paused}</b>paused</span>}
            {totals.drafts > 0 && <span><b>{totals.drafts}</b>being changed</span>}
          </div>
        )}
      </section>

      <div className="toolbar">
        <button className="btn primary" onClick={() => setMaking(true)}><Icon.plus /> New workflow</button>
      </div>

      {categories.length > 0 && (
        <div className="filter-chips" role="group" aria-label="Category">
          <button className={'tag chip-btn' + (!category ? ' on' : '')} aria-pressed={!category} onClick={() => setCategory('')}>All</button>
          {categories.map((c) => <button key={c} className={'tag chip-btn' + (category === c ? ' on' : '')} aria-pressed={category === c} onClick={() => setCategory(c)}>{c}</button>)}
          {(list || []).some((w) => !w.category) && (
            <button className={'tag chip-btn' + (category === NONE ? ' on' : '')} aria-pressed={category === NONE} onClick={() => setCategory(NONE)}>No category</button>
          )}
        </div>
      )}

      <section className="card glass">
        <div className="case-filters" style={{ marginBottom: 6 }}>
          <input className="input sm" type="search" placeholder="Name, owner or category" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search workflows" />
          <label className="toggle compact"><input type="checkbox" checked={onlyPaused} onChange={(e) => setOnlyPaused(e.target.checked)} /><span className="track" /><span>Paused only</span></label>
          {retiredCount > 0 && <label className="toggle compact"><input type="checkbox" checked={showRetired} onChange={(e) => setShowRetired(e.target.checked)} /><span className="track" /><span>Show retired ({retiredCount})</span></label>}
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        {!list ? <Skeleton rows={4} /> : list.length === 0 ? (
          <Empty title="No workflows yet">Make your first one from a ready-made workflow (purchase request, time off, access request) or from scratch, then change it to fit.
            <div style={{ marginTop: 14 }}><button className="btn primary" onClick={() => setMaking(true)}><Icon.plus /> New workflow</button></div>
          </Empty>
        ) : shown.length === 0 ? <Empty title="Nothing matches">Try other words, or show every category.</Empty> : groups.map(([cat, items]) => (
          <div key={cat || NONE} className="wf-group">
            {(categories.length > 0) && <h2 className="wf-group-title">{cat || 'No category'} <span className="count">{items.length}</span></h2>}
            <ul className="wf-list">
              {items.map((w) => (
                <li key={w.key} className={'wf-row' + (w.retired ? ' retired' : '')}>
                  <div className="wf-main">
                    <div className="wf-title">
                      <span className="row-title">{w.name}</span>
                      {w.retired ? <span className="status quiet">Retired</span> : w.paused ? <span className="status warn">New cases paused</span> : <span className="status good">Live</span>}
                      {w.draftsBy.length > 0 && <span className="tag" title="Unpublished changes">Being changed by {w.draftsBy.join(', ')}</span>}
                    </div>
                    {w.description && <div className="row-sub clamp-2">{w.description}</div>}
                    <div className="wf-facts muted small">
                      <span>Version {w.version}{w.publishedAt ? <> · published <time dateTime={w.publishedAt} title={fullDate(w.publishedAt)}>{ago(w.publishedAt)}</time>{w.publishedBy ? ` by ${w.publishedBy}` : ''}</> : ''}</span>
                      <span>{w.steps} {w.steps === 1 ? 'step' : 'steps'}</span>
                      <span>Owner: {w.owner || <i>nobody yet</i>}</span>
                      <span>Who can start: {w.whoCanStart.length ? w.whoCanStart.join(', ') : 'everyone'}</span>
                    </div>
                  </div>
                  <dl className="wf-stats">
                    <div><dt>Running</dt><dd>{w.running}</dd></div>
                    <div><dt>Open tasks</dt><dd>{w.openTasks}</dd></div>
                    <div className={w.overdue ? 'hot' : ''}><dt>Overdue</dt><dd>{w.overdue}</dd></div>
                    <div><dt>Done, 30 days</dt><dd>{w.finishedLast30}</dd></div>
                  </dl>
                  <div className="wf-actions">
                    <button className="btn sm" onClick={() => openInDesigner(w.key)} disabled={!!opening}>{opening === w.key ? <Icon.spinner /> : <Icon.flow />} Open in designer</button>
                    <button className="btn sm ghost" onClick={() => setEditing(w)} aria-label={`Settings for ${w.name}`}><Icon.gear /> Settings</button>
                    <button className="btn sm ghost" onClick={() => download(w.key)} aria-label={`Download ${w.name} as a file`} title="To bring into another Workflow God, such as from a test server to the live one"><Icon.down /> Download</button>
                  </div>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </section>

      {editing && <SettingsSheet me={me} wf={editing} categories={categories} onClose={() => setEditing(null)}
        onSaved={(l) => { setList(l); setEditing(null) }} />}
      {making && <NewWorkflow onClose={() => { setMaking(false); if (startNew) window.location.hash = '#/admin/workflows' }} onDone={() => { window.location.hash = '#/design' }} />}
    </div>
  )
}

function SettingsSheet({ me, wf, categories, onClose, onSaved }: {
  me: Me; wf: WorkflowSummary; categories: string[]; onClose: () => void; onSaved: (l: WorkflowSummary[]) => void
}) {
  const [category, setCategory] = useState(wf.category || '')
  const [owner, setOwner] = useState<{ id: string; name: string } | null>(wf.ownerId ? { id: wf.ownerId, name: wf.owner || wf.ownerId } : null)
  const [ownerQ, setOwnerQ] = useState('')
  const [matches, setMatches] = useState<{ id: string; name: string }[]>([])
  const [paused, setPaused] = useState(wf.paused)
  const [confirmRetire, setConfirmRetire] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    if (ownerQ.trim().length < 2) { setMatches([]); return }
    const live = { current: true }
    const t = window.setTimeout(() => api.people(ownerQ.trim()).then(whileLive(live, setMatches)).catch(whileLive(live, () => setMatches([]))), 250)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [ownerQ])

  const retire = async (retired: boolean) => {
    setBusy(true)
    setError('')
    try {
      const l = await api.updateWorkflow(wf.key, { retired })
      haptic('success')
      onSaved(l)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
      setBusy(false)
    }
  }

  const save = async () => {
    setBusy(true)
    setError('')
    try {
      const l = await api.updateWorkflow(wf.key, { category: category.trim(), owner: owner?.id || '', paused })
      haptic('success')
      onSaved(l)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
      setBusy(false)
    }
  }

  return (
    <div className="report-scrim" onClick={(e) => { if (e.target === e.currentTarget) onClose() }} onKeyDown={(e) => { if (e.key === 'Escape') onClose() }}>
      <section className="modal glass d-pad" role="dialog" aria-modal="true" aria-labelledby="wf-h">
        <div className="sheet-head">
          <span className="sheet-icon"><Icon.gear /></span>
          <div>
            <h3 className="h" id="wf-h" style={{ fontSize: 22 }}>{wf.name}</h3>
            <div className="muted small">These don't change the steps, so there's nothing to publish.</div>
          </div>
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        <div className="field"><label htmlFor="wf-cat">Category</label>
          <input id="wf-cat" className="input" list="wf-cats" maxLength={40} value={category} placeholder="e.g. Finance, HR, Purchasing" onChange={(e) => setCategory(e.target.value)} />
          <datalist id="wf-cats">{categories.map((c) => <option key={c} value={c} />)}</datalist>
          <div className="help">Workflows with the same category are listed together, here and on everyone's start screen.</div></div>
        <div className="field"><label htmlFor="wf-owner">Owner</label>
          {owner ? (
            <div className="wf-owner"><span>{owner.name}</span>
              <button className="btn sm ghost" onClick={() => setOwner(null)}>Change</button></div>
          ) : (
            <>
              <input id="wf-owner" className="input" value={ownerQ} placeholder="Type a name" autoComplete="off" onChange={(e) => setOwnerQ(e.target.value)} />
              {matches.length > 0 && (
                <ul className="wf-matches" role="listbox" aria-label="People">
                  {matches.slice(0, 6).map((p) => <li key={p.id}><button type="button" className="btn sm ghost" onClick={() => { setOwner(p); setOwnerQ('') }}>{p.name}</button></li>)}
                </ul>
              )}
              <button type="button" className="btn sm ghost" style={{ alignSelf: 'flex-start' }} onClick={() => setOwner({ id: me.id, name: me.name })}>Make it me</button>
            </>
          )}
          <div className="help">The person to ask about this workflow. It doesn't give them any extra access.</div></div>
        <div className="field">
          <label className="toggle"><input type="checkbox" checked={paused} onChange={(e) => setPaused(e.target.checked)} /><span className="track" /><span>Pause new cases</span></label>
          <div className="help">{paused
            ? `Nobody can start a new ${wf.name} case. The ${wf.running} already running carry on as normal.`
            : 'Use this while you fix something. Cases already running carry on, and you can switch it back at any time.'}</div></div>
        <div className="field">
          <label>{wf.retired ? 'Retired' : 'Retire'}</label>
          {wf.retired ? (
            <>
              <div className="help">Nobody can start it and it's hidden from the list. Bring it back to make it startable again.</div>
              <button type="button" className="btn sm" style={{ alignSelf: 'flex-start' }} disabled={busy} onClick={() => retire(false)}><Icon.undo /> Bring it back</button>
            </>
          ) : (
            <>
              <div className="help">For a workflow nobody should start any more. It's hidden from the list and the start screen{wf.running ? `; the ${wf.running} running ${wf.running === 1 ? 'case carries' : 'cases carry'} on to the end` : ''}. Nothing is deleted, and you can bring it back.</div>
              <button type="button" className={'btn sm ' + (confirmRetire ? 'danger solid' : 'danger')} style={{ alignSelf: 'flex-start' }} disabled={busy}
                onClick={() => { if (confirmRetire) retire(true); else { setConfirmRetire(true); window.setTimeout(() => setConfirmRetire(false), 4000) } }}>
                {confirmRetire ? `Yes, retire ${wf.name}` : 'Retire this workflow'}
              </button>
            </>
          )}
        </div>
        <div className="sheet-actions">
          <button className="btn ghost" onClick={onClose}>Cancel</button>
          <button className="btn primary" disabled={busy} onClick={save}>{busy ? <Icon.spinner /> : <Icon.check />} Save</button>
        </div>
      </section>
    </div>
  )
}
