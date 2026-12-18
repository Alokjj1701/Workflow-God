import { useEffect, useState } from 'react'
import { api, when, statusWord, CaseView, Person, Step } from './api'
import { go } from './App'

export default function CasePage({ caseId, me }: { caseId: string; me?: Person }) {
  const [c, setCase] = useState<CaseView | null>(null)
  const [error, setError] = useState('')

  const load = () => api.case(caseId).then(setCase).catch((e) => setError(e.message))
  useEffect(() => { load() }, [caseId])

  if (!c) return error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>

  return (
    <>
      <section className="card">
        <p className="crumbs"><a href="#/">Back to my work</a></p>
        <div className="row">
          <h2>#{c.number} {c.title}</h2>
          <span className={'pill ' + c.status.toLowerCase()}>{statusWord(c.status)}</span>
        </div>
        <p className="muted">
          Started by {c.startedBy} on {when(c.startedAt)} · design version {c.appVersion}
          {c.appVersion !== c.currentAppVersion && ` (the newest design is version ${c.currentAppVersion}; this case keeps its own)`}
        </p>
        <ol className="steps">
          {c.steps.map((s) => (
            <li key={s.key} className={(s.status || '').toLowerCase()}>
              <strong>{s.number}. {s.title}</strong> <span className="muted">{s.group}</span>
              <span className="pill">{statusWord(s.status)}</span>
            </li>
          ))}
        </ol>
      </section>

      <section className="card">
        <h3>Tasks</h3>
        <table>
          <thead><tr><th>Task</th><th>Status</th><th>Opened</th><th>Closed</th><th></th></tr></thead>
          <tbody>
            {[...c.runs].reverse().map((r) => (
              <tr key={r.id}>
                <td>{r.taskNumber}. {r.taskTitle}<div className="muted small">{r.group}{r.files.length > 0 && ` · ${r.files.length} file(s)`}</div></td>
                <td><span className={'pill ' + r.status.toLowerCase()}>{statusWord(r.status)}</span></td>
                <td>{when(r.openedAt)}{r.openedNote && <div className="muted small">{r.openedNote}</div>}</td>
                <td>{r.closedBy && <>{r.closedBy}, {when(r.closedAt)}</>}{r.closedNote && <div className="muted small">{r.closedNote}</div>}</td>
                <td className="nowrap">
                  {r.canWork ? <button className="primary" onClick={() => go(`/runs/${r.id}`)}>Work on it</button>
                    : <button onClick={() => go(`/runs/${r.id}`)}>View</button>}
                  {r.canEdit && r.status === 'SUBMITTED' && <button onClick={() => go(`/runs/${r.id}/edit`)}>Edit answers</button>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      {c.canReopen && <Reopen c={c} onDone={setCase} />}

      <section className="card">
        <h3>Answers so far</h3>
        {c.answers.length === 0 ? <p className="muted">Nothing yet.</p> : (
          <dl className="answers">
            {c.answers.map((a) => <div key={a.key}><dt>{a.label}</dt><dd>{a.display}</dd></div>)}
          </dl>
        )}
      </section>

      <section className="card">
        <div className="row">
          <h3>History</h3>
          {c.auditTrailIntact
            ? <span className="pill completed" title="Every entry is chained to the one before it; nothing has been changed or removed.">History checks out</span>
            : <span className="pill rejected">History has been tampered with</span>}
        </div>
        <ul className="history">
          {[...c.events].reverse().map((e, i) => (
            <li key={i}>
              <div><span className="muted small">{when(e.at)}</span> {e.summary}</div>
              {e.note && <div className="note small">“{e.note}”</div>}
              {e.changes.length > 0 && <ul className="small">{e.changes.map((ch, j) => <li key={j}>{ch}</li>)}</ul>}
              {e.hiddenChanges > 0 && <div className="muted small">{e.hiddenChanges} change(s) you are not allowed to see</div>}
            </li>
          ))}
        </ul>
      </section>
      {me?.admin && !c.canReopen && <p className="muted">This case can't be reopened right now.</p>}
    </>
  )
}

// Admin tool: pick a task, see which tasks would open again, choose to keep or clear answers.
function Reopen({ c, onDone }: { c: CaseView; onDone: (c: CaseView) => void }) {
  const [open, setOpen] = useState(false)
  const [step, setStep] = useState(c.steps.find((s) => s.status === 'DONE')?.key || c.steps[0].key)
  const [mode, setMode] = useState('from_here')
  const [keep, setKeep] = useState(true)
  const [reason, setReason] = useState('')
  const [preview, setPreview] = useState<Step[]>([])
  const [error, setError] = useState('')

  useEffect(() => {
    if (!open) return
    api.reopenPreview(c.id, step, mode).then(setPreview).catch((e) => setError(e.message))
  }, [open, step, mode, c.id])

  if (!open) return <section className="card"><button onClick={() => setOpen(true)}>Reopen part of this case…</button></section>

  const go = async () => {
    setError('')
    try {
      onDone(await api.reopen(c.id, step, mode, keep, reason))
      setOpen(false)
    } catch (e) {
      setError((e as Error).message)
    }
  }

  return (
    <section className="card panel">
      <h3>Reopen</h3>
      <label>Start again from{' '}
        <select value={step} onChange={(e) => setStep(e.target.value)}>
          {c.steps.map((s) => <option key={s.key} value={s.key}>{s.number}. {s.title} ({statusWord(s.status)})</option>)}
        </select>
      </label>
      <label><input type="radio" checked={mode === 'from_here'} onChange={() => setMode('from_here')} /> This task and everything after it</label>
      <label><input type="radio" checked={mode === 'only_this'} onChange={() => setMode('only_this')} /> Only this task</label>
      <label><input type="checkbox" checked={keep} onChange={(e) => setKeep(e.target.checked)} /> Keep the answers people gave before (they can change them)</label>
      <p className="muted">These tasks will open again: {preview.length ? preview.map((s) => `${s.number}. ${s.title}`).join(', ') : 'none'}</p>
      <textarea placeholder="Why? (shown in the history)" value={reason} onChange={(e) => setReason(e.target.value)} />
      {error && <p className="error">{error}</p>}
      <div className="actions">
        <button className="primary" onClick={go}>Reopen</button>
        <button onClick={() => setOpen(false)}>Cancel</button>
      </div>
    </section>
  )
}
