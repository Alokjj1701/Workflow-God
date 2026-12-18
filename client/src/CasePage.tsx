import { useEffect, useState } from 'react'
import { api, statusWord, CaseView, Person, Step } from './api'
import { go } from './App'
import { Callout, Icon, Skeleton, Status, ago, fullDate, haptic } from './ui'

export default function CasePage({ caseId, me }: { caseId: string; me?: Person }) {
  const [c, setCase] = useState<CaseView | null>(null)
  const [error, setError] = useState('')

  const load = () => api.case(caseId).then(setCase).catch((e) => setError(e.message))
  useEffect(() => { load() }, [caseId])

  if (!c) return error ? <Callout kind="error">{error}</Callout> : <div className="glass card"><Skeleton title rows={3} /></div>

  return (
    <div className="enter">
      <section className="card glass">
        <a className="crumb" href="#/"><Icon.back /> My work</a>
        <div className="case-head">
          <div>
            <span className="case-num">CASE #{c.number}</span>
            <h1 className="title">{c.title}</h1>
            <div className="meta">
              <span><Icon.user /> {c.startedBy}</span>
              <span title={fullDate(c.startedAt)}><Icon.clock /> {fullDate(c.startedAt)}</span>
              <span title={c.appVersion !== c.currentAppVersion ? `The newest design is version ${c.currentAppVersion}; this case keeps its own.` : undefined}>
                <Icon.layers /> Design v{c.appVersion}{c.appVersion !== c.currentAppVersion && ` · newest is v${c.currentAppVersion}`}
              </span>
            </div>
          </div>
          <Status s={c.status} />
        </div>
        <div className="stepper">
          {c.steps.map((s) => (
            <div key={s.key} className={'step ' + (s.status || 'pending').toLowerCase()}>
              <div className="step-rail">
                <span className="step-node">{s.status === 'DONE' ? <Icon.check /> : s.status === 'SKIPPED' ? null : s.status === 'ACTIVE' ? null : <span className="mono small">{s.number}</span>}</span>
                <span className="step-line" />
              </div>
              <div className="step-num">STEP {String(s.number).padStart(2, '0')}</div>
              <div className="step-title">{s.title}</div>
              <div className="step-group">{s.status === 'SKIPPED' ? 'Skipped' : s.group}</div>
            </div>
          ))}
        </div>
      </section>

      <section className="card glass">
        <div className="section-head"><h2 className="h">Tasks<span className="count">{String(c.runs.length).padStart(2, '0')}</span></h2></div>
        <div className="rows">
          {[...c.runs].reverse().map((r) => (
            <div key={r.id} className="row-item task-row">
              <span className={'num' + (r.status === 'OPEN' ? ' live' : '')}>{String(r.taskNumber).padStart(2, '0')}</span>
              <span className="row-main">
                <div className="row-title">{r.taskTitle}</div>
                <div className="row-sub">
                  {r.group}
                  {r.files.length > 0 && <> · {r.files.length} {r.files.length === 1 ? 'file' : 'files'}</>}
                  {' · '}<span title={fullDate(r.openedAt)}>opened {ago(r.openedAt)}</span>
                  {r.closedBy && <> · <span title={fullDate(r.closedAt)}>closed by {r.closedBy} {ago(r.closedAt)}</span></>}
                </div>
                {(r.openedNote || r.closedNote) && (
                  <div className="notes small">
                    {r.openedNote && <span className="muted">↳ {r.openedNote}</span>}
                    {r.closedNote && <span className="muted">“{r.closedNote}”</span>}
                  </div>
                )}
              </span>
              <Status s={r.status} />
              <span className="row-actions">
                {r.canWork ? <button className="btn primary sm" onClick={() => go(`/runs/${r.id}`)}>Work on it <Icon.arrow /></button>
                  : <button className="btn sm" onClick={() => go(`/runs/${r.id}`)}>View</button>}
                {r.canEdit && r.status === 'SUBMITTED' && <button className="btn ghost sm" onClick={() => go(`/runs/${r.id}/edit`)}><Icon.pen /> Edit</button>}
              </span>
            </div>
          ))}
        </div>
      </section>

      {c.canReopen && <Reopen c={c} onDone={setCase} />}

      <div className="grid-2">
        <section className="card glass">
          <div className="section-head"><h2 className="h">Answers so far</h2></div>
          {c.answers.length === 0 ? <p className="muted">Nothing yet.</p> : (
            <dl className="answers">
              {c.answers.map((a) => (
                <div key={a.key} className={a.display.length > 48 ? 'wide' : undefined}>
                  <dt>{a.label}</dt>
                  {a.value === null || a.value === undefined || a.value === ''
                    ? <dd className="muted" style={{ fontStyle: 'italic' }}>Not filled in</dd>
                    : <dd className={typeof a.value === 'number' ? 'mono' : undefined}>{a.display}</dd>}
                </div>
              ))}
            </dl>
          )}
        </section>

        <section className="card glass">
          <div className="section-head">
            <h2 className="h">History</h2>
            {c.auditTrailIntact
              ? <span className="seal" title="Every entry is chained to the one before it; nothing has been changed or removed."><Icon.shield /> Verified</span>
              : <span className="seal broken"><Icon.alert /> Tampered with</span>}
          </div>
          <ul className="timeline">
            {[...c.events].reverse().map((e, i) => (
              <li key={i}>
                <div className="tl-time" title={fullDate(e.at)}>{fullDate(e.at)}</div>
                <div className="tl-summary">{e.summary}</div>
                {e.note && <div className="tl-note">“{e.note}”</div>}
                {e.changes.length > 0 && <ul className="tl-changes">{e.changes.map((ch, j) => <li key={j}>{ch}</li>)}</ul>}
                {e.hiddenChanges > 0 && <div className="muted small" style={{ marginTop: 6 }}><Icon.lock /> {e.hiddenChanges} {e.hiddenChanges === 1 ? 'change' : 'changes'} you are not allowed to see</div>}
              </li>
            ))}
          </ul>
        </section>
      </div>
      {me?.admin && !c.canReopen && <p className="muted small" style={{ marginTop: 18 }}>This case can't be reopened right now.</p>}
    </div>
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
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open) return
    api.reopenPreview(c.id, step, mode).then(setPreview).catch((e) => setError(e.message))
  }, [open, step, mode, c.id])

  if (!open) {
    return (
      <section className="card glass" style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 16, padding: '20px 24px 20px 30px' }}>
        <div><div style={{ fontWeight: 500 }}>Admin</div><div className="muted small">Send the case back to an earlier task, keeping or clearing answers.</div></div>
        <button className="btn" onClick={() => setOpen(true)}><Icon.undo /> Reopen part of this case</button>
      </section>
    )
  }

  const submit = async () => {
    setError('')
    setBusy(true)
    try {
      onDone(await api.reopen(c.id, step, mode, keep, reason))
      haptic('success')
      setOpen(false)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="sheet glass warn" style={{ marginTop: 0, marginBottom: 18 }}>
      <div className="sheet-head">
        <span className="sheet-icon"><Icon.undo /></span>
        <div><h3 className="h" style={{ fontSize: 22 }}>Reopen</h3><div className="muted small">Pick where the case starts again.</div></div>
      </div>
      <select className="input" value={step} onChange={(e) => setStep(e.target.value)} aria-label="Start again from">
        {c.steps.map((s) => <option key={s.key} value={s.key}>{s.number}. {s.title} ({statusWord(s.status) || 'Not started'})</option>)}
      </select>
      <div className="choices">
        <label className={'choice' + (mode === 'from_here' ? ' on' : '')}>
          <input type="radio" checked={mode === 'from_here'} onChange={() => setMode('from_here')} />
          <span className="dot" /><span><b>This task and everything after it</b><span>Later tasks run again too.</span></span>
        </label>
        <label className={'choice' + (mode === 'only_this' ? ' on' : '')}>
          <input type="radio" checked={mode === 'only_this'} onChange={() => setMode('only_this')} />
          <span className="dot" /><span><b>Only this task</b><span>Everything else stays as it is.</span></span>
        </label>
      </div>
      <label className="toggle">
        <input type="checkbox" checked={keep} onChange={(e) => setKeep(e.target.checked)} />
        <span className="track" />
        <span>Keep the answers people gave before <span className="muted">(they can change them)</span></span>
      </label>
      <div>
        <div className="eyebrow" style={{ marginBottom: 8 }}>Will open again</div>
        <div className="preview-chips">
          {preview.length ? preview.map((s) => <span key={s.key} className="tag">{s.number}. {s.title}</span>) : <span className="muted small">None</span>}
        </div>
      </div>
      <textarea placeholder="Why? (shown in the history)" value={reason} onChange={(e) => setReason(e.target.value)} />
      {error && <Callout kind="error">{error}</Callout>}
      <div className="sheet-actions">
        <button className="btn ghost" onClick={() => setOpen(false)}>Cancel</button>
        <button className="btn primary" disabled={busy} onClick={submit}>{busy ? <Icon.spinner /> : <Icon.undo />} Reopen</button>
      </div>
    </section>
  )
}
