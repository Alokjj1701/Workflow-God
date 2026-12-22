import { useEffect, useRef, useState } from 'react'
import { api, statusWord, Answer, CaseView, Comment, Person, Run, Step } from './api'
import { go } from './App'
import { Callout, Icon, Skeleton, Status, ago, fullDate, haptic, whileLive, useTitle, usePrinting } from './ui'
import { ReadTable, show } from './FieldInput'

export default function CasePage({ caseId, me }: { caseId: string; me?: Person }) {
  const [c, setCase] = useState<CaseView | null>(null)
  const [error, setError] = useState('')
  const [allEvents, setAllEvents] = useState(false)
  const [findAnswer, setFindAnswer] = useState('')
  const printing = usePrinting()
  useTitle(c ? `${c.title} · ${c.number}` : 'Case')

  const load = () => api.case(caseId).then(setCase).catch((e) => setError(e.message))
  useEffect(() => { load() }, [caseId])
  // Long workflows don't fit across the page: bring the step that's happening now into view.
  const stepperRef = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const el = stepperRef.current
    const now = el?.querySelector<HTMLElement>('.step.active')
    if (el && now) el.scrollLeft = Math.max(0, now.offsetLeft - el.offsetLeft - el.clientWidth / 3)
  }, [c?.id, c?.steps.map((s) => s.status).join()])

  if (!c) return error ? <Callout kind="error">{error}</Callout> : <div className="glass card"><Skeleton title rows={3} /></div>
  const needle = printing ? '' : findAnswer.trim().toLowerCase()
  const shownAnswers = !needle ? c.answers : c.answers.filter((a) => a.label.toLowerCase().includes(needle)
    || (typeof a.value === 'string' ? a.value : a.display).toLowerCase().includes(needle))

  return (
    <div className="enter">
      <section className="card glass">
        <div className="crumbs">
          <a className="crumb" href="#/"><Icon.back /> My work</a>
          {c.parent && <a className="crumb" href={`#/cases/${c.parent.id}`}><span className="crumb-sep">/</span>Part of #{c.parent.number} {c.parent.title}</a>}
        </div>
        <div className="case-head">
          <div>
            <span className="case-num">{c.parent ? 'SUB-CASE' : 'CASE'} #{c.number} · {c.appName.toUpperCase()}</span>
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
        <WhereItStands c={c} />
        <div className="stepper" ref={stepperRef}>
          {c.steps.map((s) => (
            <div key={s.key} className={'step ' + (s.status || 'pending').toLowerCase()} aria-current={s.status === 'ACTIVE' ? 'step' : undefined}>
              <div className="step-rail">
                <span className="step-node">{s.status === 'DONE' ? <Icon.check /> : s.status === 'SKIPPED' ? null : s.status === 'ACTIVE' ? null : s.kind === 'subflow' ? <Icon.branch /> : <span className="mono small">{s.number}</span>}</span>
                <span className="step-line" />
              </div>
              <div className="step-num">{s.kind === 'subflow' ? 'SUB-CASES' : `STEP ${String(s.number).padStart(2, '0')}`}</div>
              <div className="step-title">{s.title}</div>
              <div className="step-group">{s.status === 'SKIPPED' ? 'Skipped' : s.group}</div>
            </div>
          ))}
        </div>
      </section>

      {c.children.length > 0 && (
        <section className="card glass">
          <div className="section-head"><h2 className="h">Sub-cases<span className="count">{String(c.children.length).padStart(2, '0')}</span></h2></div>
          <div className="rows">
            {c.children.map((ch) => (
              <a key={ch.id} className="row-item task-row" href={`#/cases/${ch.id}`}>
                <span className="num"><Icon.branch /></span>
                <span className="row-main">
                  <div className="row-title">#{ch.number} {ch.title}</div>
                  <div className="row-sub">{ch.stepTitle}{ch.item !== null && <> · row {ch.item + 1}</>}{ch.openTasks > 0 && <> · {ch.openTasks} open {ch.openTasks === 1 ? 'task' : 'tasks'}</>}</div>
                </span>
                <Status s={ch.status} />
                <span className="row-actions"><Icon.arrow /></span>
              </a>
            ))}
          </div>
        </section>
      )}

      <section className="card glass">
        <div className="section-head"><h2 className="h">Tasks<span className="count">{String(c.runs.length).padStart(2, '0')}</span></h2></div>
        <div className="rows">
          {[...c.runs].reverse().map((r) => (
            <div key={r.id} className="row-item task-row">
              <span className={'num' + (r.status === 'OPEN' ? ' live' : '')}>{String(r.taskNumber).padStart(2, '0')}</span>
              <span className="row-main">
                <div className="row-title">{r.taskTitle}</div>
                <div className="row-sub">
                  {r.claimedBy ? <>Taken by {r.claimedBy}</> : r.assignee || r.group}
                  {r.reason === 'RETURNED' && <> · <span className="warn-tag">sent back</span></>}
                  {r.reason === 'REOPENED' && <> · <span className="warn-tag">reopened</span></>}
                  {r.status === 'OPEN' && r.dueAt && <> · <span className={'due' + (r.overdue ? ' overdue' : '')} title={fullDate(r.dueAt)}>{r.overdue ? 'overdue' : 'due ' + fullDate(r.dueAt)}</span></>}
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
                {r.status === 'OPEN' && (r.canAssign || r.canRelease) && <AssignButton r={r} onDone={(v) => { if (v) setCase(v); else load() }} />}
              </span>
            </div>
          ))}
        </div>
      </section>

      {c.upgrade && <MoveToNewest c={c} onDone={setCase} />}
      {c.canReopen && <Reopen c={c} onDone={setCase} />}

      <div className="grid-2">
        <section className="card glass">
          <div className="section-head"><h2 className="h">Answers so far</h2>
            {c.answers.length > 20 && <span className="muted small mono">{c.answers.length}</span>}</div>
          {c.answers.length > 20 && (
            <input className="input sm answers-find" type="search" maxLength={200} aria-label="Find an answer" placeholder="Find an answer by question or text"
              value={findAnswer} onChange={(e) => setFindAnswer(e.target.value)} />
          )}
          {c.answers.length === 0 ? <p className="muted">Nothing yet.</p> : shownAnswers.length === 0 ? <p className="muted">No answer matches “{findAnswer}”.</p> : (
            <dl className="answers">
              {shownAnswers.map((a) => (
                <div key={a.key} className={a.display.length > 48 || (typeof a.value === 'string' && (a.value.length > 48 || a.value.includes('\n'))) || a.type === 'long_text' || a.type === 'table' || a.type === 'file' ? 'wide' : undefined}>
                  <dt>{a.label}</dt>
                  <AnswerValue a={a} />
                </div>
              ))}
            </dl>
          )}
        </section>

        <Comments c={c} />

        <section className="card glass">
          <div className="section-head">
            <h2 className="h">History</h2>
            {c.auditTrailIntact
              ? <span className="seal" title="Every entry is chained to the one before it; nothing has been changed or removed."><Icon.shield /> Verified</span>
              : <span className="seal broken"><Icon.alert /> Tampered with</span>}
          </div>
          <ul className="timeline">
            {[...c.events].reverse().slice(0, allEvents || printing ? undefined : RECENT).map((e, i) => (
              <li key={i}>
                <div className="tl-time" title={fullDate(e.at)}>{fullDate(e.at)}</div>
                <div className="tl-summary">{e.summary}</div>
                {e.note && <div className="tl-note">“{e.note}”</div>}
                {e.changes.length > 0 && <Changes list={e.changes} />}
                {e.hiddenChanges > 0 && <div className="muted small" style={{ marginTop: 6 }}><Icon.lock /> {e.hiddenChanges} {e.hiddenChanges === 1 ? 'change' : 'changes'} you are not allowed to see</div>}
              </li>
            ))}
          </ul>
          {c.events.length > RECENT && (
            <button type="button" className="btn ghost sm" style={{ marginTop: 10 }} aria-expanded={allEvents} onClick={() => setAllEvents(!allEvents)}>
              {allEvents ? 'Show only the latest' : `Show all ${c.events.length} entries`}
            </button>
          )}
        </section>
      </div>
      {me?.admin && !c.canReopen && <p className="muted small" style={{ marginTop: 18 }}>This case can't be reopened right now.</p>}
      <p className="muted small" style={{ marginTop: 12 }}><button type="button" className="link-btn small" onClick={() => window.print()}><Icon.layers /> Print this case</button> (every answer and the whole history)</p>
      {me?.admin && <p className="muted small" style={{ marginTop: 12 }}><a href={api.caseExportUrl(c.id)} download><Icon.upload /> <u>Export this case</u></a> (everything about it, as a file)</p>}
      {me?.admin && <HoldControl caseId={c.id} />}
    </div>
  )
}

// Long cases build up long histories: the latest entries show first, the rest one press away.
const RECENT = 15

function Changes({ list }: { list: string[] }) {
  const [all, setAll] = useState(false)
  const printing = usePrinting()
  const shown = all || printing || list.length <= 6 ? list : list.slice(0, 5)
  return (
    <ul className="tl-changes">
      {shown.map((ch, j) => <li key={j}>{ch}</li>)}
      {shown.length < list.length && <li><button type="button" className="link-btn small" onClick={() => setAll(true)}>and {list.length - shown.length} more</button></li>}
    </ul>
  )
}

function AnswerValue({ a }: { a: Answer }) {
  const empty = a.value === null || a.value === undefined || a.value === '' || (Array.isArray(a.value) && a.value.length === 0)
  if (empty) return <dd className="muted" style={{ fontStyle: 'italic' }}>Not filled in</dd>
  if (a.type === 'table' && Array.isArray(a.value)) {
    return <dd><ReadTable label={a.label} columns={a.columns} rows={a.value as Record<string, unknown>[]} /></dd>
  }
  if (a.type === 'file' || a.type === 'multi_choice' || a.type === 'yes_no' || a.type === 'date' || a.type === 'money' || a.type === 'number') return <dd>{show(a, a.value)}</dd>
  // Text is shown in full, line breaks kept (the short "display" form is cut at 80 characters, for the history).
  if (typeof a.value === 'string') return <LongText text={a.value} />
  return <dd className={typeof a.value === 'number' ? 'mono' : undefined}>{a.display}</dd>
}

function LongText({ text }: { text: string }) {
  const [all, setAll] = useState(false)
  const long = text.length > 700 || text.split('\n').length > 10
  return (
    <dd className="answer-text">
      <div className={long && !all ? 'clamped' : undefined}>{text}</div>
      {long && <button type="button" className="link-btn small" aria-expanded={all} onClick={() => setAll(!all)}>{all ? 'Show less' : 'Show all'}</button>}
    </dd>
  )
}

// Admin tool: move a running case (and its sub-cases) to the newest design, when nothing it has done is affected.
function MoveToNewest({ c, onDone }: { c: CaseView; onDone: (c: CaseView) => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const u = c.upgrade!
  const move = async () => {
    setBusy(true)
    setError('')
    try {
      onDone(await api.moveToNewest(c.id))
      haptic('success')
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <section className="card glass upgrade-card">
      <div className="upgrade-row">
        <span className="icon-well sm"><Icon.layers /></span>
        <div className="row-main">
          <div style={{ fontWeight: 500 }}>This case follows design v{c.appVersion}. The newest is v{u.toVersion}.</div>
          <div className="muted small">{u.canMove ? 'Nothing it has done is affected, so it can move. Its sub-cases move with it and the history records the move.' : u.reason}</div>
        </div>
        {u.canMove && <button className="btn" disabled={busy} onClick={move}>{busy ? <Icon.spinner /> : <Icon.arrow />} Move to v{u.toVersion}</button>}
      </div>
      {error && <Callout kind="error">{error}</Callout>}
    </section>
  )
}

// Admins can hand an open task to one person; the person who took a task can give it back.
function AssignButton({ r, onDone }: { r: Run; onDone: (c: CaseView | null) => void }) {
  const [open, setOpen] = useState(false)
  const [to, setTo] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [matches, setMatches] = useState<{ id: string; name: string }[]>([])
  useEffect(() => {
    if (!open || !r.canAssign || to.trim().length < 2) { setMatches([]); return }
    const live = { current: true }
    const t = window.setTimeout(() => {
      api.users({ q: to.trim(), active: true, limit: 6 }).then(whileLive(live, (res) => setMatches(res.people))).catch(whileLive(live, () => setMatches([])))
    }, 250)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [to, open, r.canAssign])
  if (!r.canAssign) {
    return <button className="btn ghost sm" disabled={busy} onClick={async () => { setBusy(true); try { await api.release(r.id); onDone(null) } finally { setBusy(false) } }}>Give back</button>
  }
  if (!open) return <button className="btn ghost sm" onClick={() => setOpen(true)}><Icon.user /> Give to…</button>
  const submit = async () => {
    setBusy(true)
    setError('')
    try {
      onDone(await api.assign(r.id, to.trim(), note))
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
    <div className="assign-pop glass">
      <input className="input sm" autoFocus placeholder="Name or login" aria-label="Person to give the task to" value={to} onChange={(e) => setTo(e.target.value)} />
      {matches.length > 0 && (
        <div className="assign-matches">
          {matches.map((m) => <button key={m.id} type="button" className={'chip-btn' + (to === m.id ? ' on' : '')} onClick={() => setTo(m.id)}>{m.name} <span className="mono muted">{m.id}</span></button>)}
        </div>
      )}
      <input className="input sm" placeholder="Note for them (optional)" aria-label="Note for them" value={note} onChange={(e) => setNote(e.target.value)} />
      {error && <div className="field-error"><Icon.alert />{error}</div>}
      <div className="sheet-actions">
        <button className="btn ghost sm" onClick={() => setOpen(false)}>Cancel</button>
        <button className="btn primary sm" disabled={busy || !to.trim()} onClick={submit}>{busy ? <Icon.spinner /> : <Icon.check />} Give task</button>
      </div>
    </div>
  )
}

// Admin tool: pick a task, see which tasks would open again, choose to keep or clear answers.
function Reopen({ c, onDone }: { c: CaseView; onDone: (c: CaseView) => void }) {
  const [open, setOpen] = useState(false)
  const tasks = c.steps.filter((s) => s.kind !== 'subflow')
  const [step, setStep] = useState(tasks.find((s) => s.status === 'DONE')?.key || tasks[0]?.key || c.steps[0].key)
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
        {tasks.map((s) => <option key={s.key} value={s.key}>{s.number}. {s.title} ({statusWord(s.status) || 'Not started'})</option>)}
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
          {preview.length ? preview.map((s) => <span key={s.key} className="tag">{s.number !== null ? `${s.number}. ` : ''}{s.title}</span>) : <span className="muted small">None</span>}
        </div>
      </div>
      <textarea placeholder="Why? (shown in the history)" aria-label="Why you are reopening (shown in the history)" value={reason} onChange={(e) => setReason(e.target.value)} />
      {error && <Callout kind="error">{error}</Callout>}
      <div className="sheet-actions">
        <button className="btn ghost" onClick={() => setOpen(false)}>Cancel</button>
        <button className="btn primary" disabled={busy} onClick={submit}>{busy ? <Icon.spinner /> : <Icon.undo />} Reopen</button>
      </div>
    </section>
  )
}

// Questions and notes about a case. Writing @login tells that person, if they can see the case.
function Comments({ c }: { c: CaseView }) {
  const [list, setList] = useState<Comment[] | null>(null)
  const [body, setBody] = useState('')
  const [runId, setRunId] = useState('')
  const [matches, setMatches] = useState<{ id: string; name: string }[]>([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const box = useRef<HTMLTextAreaElement>(null)

  useEffect(() => { api.comments(c.id).then(setList).catch((e) => setError(e.message)) }, [c.id])

  // The word being typed at the cursor, when it starts with @.
  const partial = () => {
    const el = box.current
    if (!el) return null
    const before = body.slice(0, el.selectionStart)
    const m = /(?:^|[\s(])@([A-Za-z0-9._-]{2,})$/.exec(before)
    return m ? { text: m[1], start: before.length - m[1].length - 1, end: before.length } : null
  }
  useEffect(() => {
    const p = partial()
    if (!p) { setMatches([]); return }
    const live = { current: true }
    const t = window.setTimeout(() => api.people(p.text).then(whileLive(live, setMatches)).catch(whileLive(live, () => setMatches([]))), 200)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [body])

  const pick = (id: string) => {
    const p = partial()
    if (!p) return
    const next = body.slice(0, p.start) + '@' + id + ' ' + body.slice(p.end)
    setBody(next)
    setMatches([])
    window.setTimeout(() => { const el = box.current; if (el) { el.focus(); const at = p.start + id.length + 2; el.setSelectionRange(at, at) } }, 0)
  }

  const send = async () => {
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const r = await api.comment(c.id, body.trim(), runId || undefined)
      setList((l) => [...(l || []), r.comment])
      setBody('')
      haptic('success')
      if (r.notTold.length) setNotice(`${r.notTold.map((p) => p.name).join(', ')} can't see this case, so ${r.notTold.length === 1 ? 'wasn\'t' : 'weren\'t'} told.`)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="card glass" aria-labelledby="comments-h">
      <div className="section-head"><h2 className="h" id="comments-h">Comments</h2>{list && list.length > 0 && <span className="muted small">{list.length}</span>}</div>
      {!list ? <Skeleton rows={2} /> : list.length === 0 ? <p className="muted small" style={{ marginTop: 0 }}>No comments yet. Ask a question or leave a note for the next person.</p> : (
        <ul className="comment-list">
          {list.map((m) => (
            <li key={m.id}>
              <div className="tl-time" title={fullDate(m.at)}><b className="comment-author">{m.author}</b> · {ago(m.at)}{m.taskTitle && <> · about {m.taskTitle}</>}</div>
              <div className="comment-body">{withMentions(m.body, m.mentions.map((x) => x.id))}</div>
            </li>
          ))}
        </ul>
      )}
      <div className="comment-form">
        <label className="sr-only" htmlFor="comment-box">Write a comment</label>
        <textarea id="comment-box" ref={box} className="input" rows={3} maxLength={4000} value={body} placeholder="Write a comment. Type @ and a name to tell someone."
          onChange={(e) => setBody(e.target.value)}
          onKeyDown={(e) => { if ((e.metaKey || e.ctrlKey) && e.key === 'Enter' && body.trim() && !busy) send() }} />
        {matches.length > 0 && (
          <div className="assign-matches" role="listbox" aria-label="People to mention">
            {matches.map((m) => <button key={m.id} type="button" role="option" aria-selected={false} className="chip-btn" onClick={() => pick(m.id)}>{m.name} <span className="mono muted">@{m.id}</span></button>)}
          </div>
        )}
        <div className="comment-actions">
          <select className="input sm" value={runId} onChange={(e) => setRunId(e.target.value)} aria-label="What the comment is about">
            <option value="">About the whole case</option>
            {c.runs.map((r) => <option key={r.id} value={r.id}>About {r.taskTitle}</option>)}
          </select>
          <button className="btn primary sm" disabled={busy || !body.trim()} onClick={send}>{busy ? <Icon.spinner /> : <Icon.check />} Post comment</button>
        </div>
        {error && <div className="field-error" role="alert"><Icon.alert />{error}</div>}
        {notice && <div className="muted small" role="status">{notice}</div>}
      </div>
    </section>
  )
}

// Shows the text as written, with @names of people who were told in bold.
function withMentions(text: string, told: string[]) {
  if (!told.length) return text
  const parts = text.split(/(@[A-Za-z0-9][A-Za-z0-9._-]*)/)
  return parts.map((p, i) => {
    const id = p.startsWith('@') ? p.slice(1).replace(/[._-]+$/, '') : ''
    return id && told.includes(id) ? <b key={i} className="mention">{p}</b> : <span key={i}>{p}</span>
  })
}

// Admins: keep a case from being removed by the clean-up of old finished cases (an audit, a legal matter).
function HoldControl({ caseId }: { caseId: string }) {
  const [hold, setHold] = useState<{ onHold: boolean; reason: string | null; by: string | null; at: string | null } | null>(null)
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState('')
  const [error, setError] = useState('')
  useEffect(() => { api.caseHold(caseId).then(setHold).catch(() => setHold(null)) }, [caseId])
  if (!hold) return null
  const save = async (on: boolean) => {
    setError('')
    try {
      setHold(await api.setCaseHold(caseId, on, reason.trim()))
      setOpen(false)
      setReason('')
      haptic('success')
    } catch (e) {
      setError((e as Error).message)
    }
  }
  if (hold.onHold) {
    return (
      <p className="muted small" style={{ marginTop: 8 }} role="status">
        <Icon.lock /> On hold{hold.by && <> by {hold.by}</>}{hold.at && <> {ago(hold.at)}</>}: {hold.reason}. It won't be removed by the clean-up of old cases.{' '}
        <button className="btn ghost sm" onClick={() => save(false)}>Take off hold</button>
        {error && <span className="field-error"><Icon.alert />{error}</span>}
      </p>
    )
  }
  if (!open) return <p className="muted small" style={{ marginTop: 8 }}><button className="btn ghost sm" onClick={() => setOpen(true)}><Icon.lock /> Put on hold</button> (keep it from the clean-up of old cases)</p>
  return (
    <div className="d-inline" style={{ marginTop: 8, gap: 8, display: 'flex', flexWrap: 'wrap' }}>
      <input className="input sm" autoFocus maxLength={500} placeholder="Why, e.g. internal audit 2027" aria-label="Why the case is on hold" value={reason} onChange={(e) => setReason(e.target.value)} />
      <button className="btn primary sm" disabled={!reason.trim()} onClick={() => save(true)}><Icon.check /> Put on hold</button>
      <button className="btn ghost sm" onClick={() => setOpen(false)}>Cancel</button>
      {error && <span className="field-error" role="alert"><Icon.alert />{error}</span>}
    </div>
  )
}

// One plain line on where a case stands: what's happening now, with whom, and how far along it is.
function WhereItStands({ c }: { c: CaseView }) {
  const done = c.steps.filter((s) => s.status === 'DONE' || s.status === 'SKIPPED').length
  const now = c.steps.filter((s) => s.status === 'ACTIVE')
  const total = c.steps.length
  let text: string
  if (c.status === 'COMPLETED') text = 'Finished. Every step is done.'
  else if (c.status === 'REJECTED') text = `Rejected after ${done} of ${total} steps.`
  else if (c.status === 'CANCELLED') text = `Cancelled after ${done} of ${total} steps.`
  else if (now.length === 0) text = `${done} of ${total} steps done.`
  else {
    const who = [...new Set(now.map((s) => (s.kind === 'subflow' ? 'sub-cases' : s.group)))].join(', ')
    const what = now.length === 1 ? now[0].title : `${now.length} steps at once (${now.slice(0, 3).map((s) => s.title).join(', ')}${now.length > 3 ? '…' : ''})`
    text = `Now: ${what}, with ${who}. ${done} of ${total} steps done.`
  }
  return (
    <div className="case-now">
      <div className="case-now-bar" role="progressbar" aria-label="Steps done" aria-valuemin={0} aria-valuemax={total} aria-valuenow={done}>
        <span style={{ width: `${total ? Math.round((done / total) * 100) : 0}%` }} />
      </div>
      <p>{text}</p>
    </div>
  )
}
