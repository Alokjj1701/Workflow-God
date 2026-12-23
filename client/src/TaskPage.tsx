import { useEffect, useRef, useState } from 'react'
import { api, ApiError, statusWord, FormView } from './api'
import { go } from './App'
import FieldInput from './FieldInput'
import { Callout, Icon, Skeleton, ago, fullDate, haptic, useTitle } from './ui'

// One task's form. The server decides what is shown, required or locked; this page draws it
// and asks the server again as answers change, so conditions update while someone types.
export default function TaskPage({ runId, edit }: { runId: string; edit: boolean }) {
  const [form, setForm] = useState<FormView | null>(null)
  const [answers, setAnswers] = useState<Record<string, unknown>>({})
  const [errors, setErrors] = useState<Record<string, string>>({})
  const [message, setMessage] = useState('')
  // Someone else acted on this task meanwhile (took it, sent it, or the case moved on).
  const [stale, setStale] = useState(false)
  const [busy, setBusy] = useState(false)
  const [checkFailed, setCheckFailed] = useState(false)
  const [dirty, setDirty] = useState(false)
  const summary = useRef<HTMLDivElement>(null)
  const [mode, setMode] = useState<'' | 'back' | 'reject'>('')
  const [backTo, setBackTo] = useState('')
  const [note, setNote] = useState('')
  const [over, setOver] = useState(false)
  const [uploading, setUploading] = useState(false)
  const timer = useRef<number>()
  // Answers are kept on the server a moment after each change, so a closed tab or a dropped
  // connection doesn't lose a long form. "fresh" is the form as it was before any kept answers.
  const keepTimer = useRef<number>()
  const unkept = useRef<Record<string, unknown> | null>(null)
  const fresh = useRef<Record<string, unknown>>({})
  const [keptAt, setKeptAt] = useState<string | null>(null)
  const [keepFailed, setKeepFailed] = useState(false)
  const [restored, setRestored] = useState<string | null>(null)
  const sheet = useRef<HTMLDivElement>(null)
  useTitle(form ? (form.taskTitle || 'Task') + (form.caseNumber ? ` · ${form.caseNumber}` : '') : 'Task')

  useEffect(() => {
    api.form(runId, edit).then(async (f) => {
      const start: Record<string, unknown> = {}
      f.sections.forEach((s) => s.fields.forEach((fl) => { if (fl.editable) start[fl.key] = fl.value }))
      fresh.current = start
      if (f.buttons.sendBack?.to.length) setBackTo(f.buttons.sendBack.to[0].key)
      const kept = !edit && f.canWork ? await api.keptAnswers(runId).catch(() => null) : null
      const back = kept ? Object.fromEntries(Object.entries(kept.answers).filter(([k]) => k in start)) : {}
      if (kept && Object.keys(back).length) {
        const merged = { ...start, ...back }
        setAnswers(merged)
        setKeptAt(kept.savedAt)
        setRestored(kept.savedAt)
        // Ask again with the kept answers, so questions that depend on them show.
        setForm(await api.draft(runId, merged).catch(() => f))
      } else {
        setAnswers(start)
        setForm(f)
      }
    }).catch((e) => setMessage(e.message))
  }, [runId, edit])

  // Leaving the page (another screen, or a link in the top bar) keeps whatever was typed last.
  useEffect(() => () => {
    window.clearTimeout(keepTimer.current)
    if (unkept.current) api.keepAnswers(runId, unkept.current).catch(() => {})
  }, [runId])

  // Leaving with answers that haven't been sent asks first, so nothing typed is lost by accident.
  useEffect(() => {
    if (!dirty) return
    const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = '' }
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])

  useEffect(() => {
    if (mode) sheet.current?.scrollIntoView({ behavior: 'smooth', block: 'center' })
  }, [mode])

  const change = (key: string, v: unknown) => {
    const next = { ...answers, [key]: v }
    setAnswers(next)
    setErrors((e) => ({ ...e, [key]: '' }))
    setDirty(true)
    if (edit) return
    unkept.current = next
    window.clearTimeout(keepTimer.current)
    keepTimer.current = window.setTimeout(() => {
      const sending = next
      api.keepAnswers(runId, sending).then((k) => {
        if (unkept.current === sending) { unkept.current = null; setDirty(false) }
        setKeptAt(k.savedAt)
        setKeepFailed(false)
      }).catch(() => setKeepFailed(true))
    }, 1200)
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(() => {
      api.draft(runId, next).then((f) => { setForm(f); setCheckFailed(false) }).catch(() => setCheckFailed(true))
    }, 300)
  }

  const act = async (fn: () => Promise<{ id: string }>) => {
    setBusy(true)
    setMessage('')
    setStale(false)
    try {
      window.clearTimeout(keepTimer.current)
      unkept.current = null
      const c = await fn()
      haptic('success')
      setDirty(false)
      go(`/cases/${c.id}`)
    } catch (e) {
      const err = e as ApiError
      haptic('warn')
      setMessage(err.message)
      setStale(err.status === 409)
      // Not sent, so keep a copy of what's on screen, as typing would have.
      if (!edit && err.status !== 409) api.keepAnswers(runId, answers).then((k) => setKeptAt(k.savedAt)).catch(() => {})
      setErrors(err.fieldErrors || {})
      if (Object.keys(err.fieldErrors || {}).length) window.setTimeout(() => { summary.current?.scrollIntoView({ behavior: 'smooth', block: 'center' }); summary.current?.focus({ preventScroll: true }) }, 50)
    } finally {
      setBusy(false)
    }
  }

  const onlyShown = () => {
    const shown = new Set(form!.sections.flatMap((s) => s.fields.filter((f) => f.editable).map((f) => f.key)))
    return Object.fromEntries(Object.entries(answers).filter(([k]) => shown.has(k)))
  }

  const upload = async (file: File) => {
    setMessage('')
    setUploading(true)
    try {
      await api.upload(runId, file)
      setForm(await api.draft(runId, answers))
      haptic('success')
    } catch (e) {
      haptic('warn')
      setMessage((e as Error).message)
    } finally {
      setUploading(false)
    }
  }

  const take = async (claim: boolean) => {
    setBusy(true)
    setMessage('')
    try {
      const f = claim ? await api.claim(runId) : await api.release(runId)
      setForm(f)
      haptic('success')
    } catch (e) {
      haptic('warn')
      setMessage((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  const startOver = async () => {
    window.clearTimeout(keepTimer.current)
    unkept.current = null
    await api.forgetAnswers(runId).catch(() => {})
    setAnswers(fresh.current)
    setErrors({})
    setRestored(null)
    setKeptAt(null)
    setDirty(false)
    api.draft(runId, fresh.current).then(setForm).catch(() => {})
  }

  const toggle = (m: 'back' | 'reject') => {
    setMode(mode === m ? '' : m)
    setNote('')
  }

  if (!form) {
    return message ? <Callout kind="error">{message}</Callout> : (
      <div className="glass card"><Skeleton title rows={4} /></div>
    )
  }
  const working = edit || form.canWork
  const b = form.buttons
  const canAddFile = working && form.attachments.files.length < form.attachments.maxFiles
  const blankValue = (v: unknown) => v === null || v === undefined || v === '' || (Array.isArray(v) && v.length === 0)
  const requiredFields = working && !edit ? form.sections.flatMap((s) => s.fields.filter((f) => f.editable && f.required)) : []
  const requiredDone = requiredFields.filter((f) => !blankValue(answers[f.key])).length
  const labels: Record<string, string> = Object.fromEntries(form.sections.flatMap((s) => s.fields.map((f) => [f.key, f.label])))
  const problems = Object.entries(errors).filter(([, m]) => m)
  const jump = (key: string) => {
    const el = document.getElementById('f-' + key) || document.querySelector<HTMLElement>(`[id^="f-${key}-"]`)
    el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
    window.setTimeout(() => (el?.querySelector<HTMLElement>('input, select, textarea, button') || el)?.focus({ preventScroll: true }), 300)
  }

  return (
    <div className="enter">
      <div className="form-head">
        <div className="crumbs">
          {form.parent && <a className="crumb" href={`#/cases/${form.parent.id}`}>#{form.parent.number} {form.parent.title}<span className="crumb-sep">/</span></a>}
          <a className="crumb" href={`#/cases/${form.caseId}`}><Icon.back /> #{form.caseNumber} {form.caseTitle}</a>
        </div>
        <span className="task-num">TASK {String(form.taskNumber).padStart(2, '0')}<span className="slash">/</span><span className="muted">{edit ? 'EDITING ANSWERS' : statusWord(form.status).toUpperCase()}</span></span>
        <h1 className="title">{form.taskTitle}</h1>
        {form.taskDescription && <p className="lede">{form.taskDescription}</p>}
        <div className="task-meta">
          <span><Icon.users /> {form.assignee || 'Unassigned'}</span>
          {form.claimedBy && <span><Icon.user /> Taken by {form.claimedBy}</span>}
          {form.dueAt && <span className={'due' + (form.overdue ? ' overdue' : '')} title={fullDate(form.dueAt)}><Icon.clock /> {form.overdue ? 'Overdue, was due ' : 'Due '}{fullDate(form.dueAt)}</span>}
          <span className="spacer" />
          {form.canClaim && <button className="btn primary sm" disabled={busy} onClick={() => take(true)}><Icon.user /> Take this task</button>}
          {form.canRelease && <button className="btn sm" disabled={busy} onClick={() => take(false)}>Give back to the queue</button>}
        </div>
        {(form.openedNote || !working || edit) && (
          <div className="callouts">
            {form.openedNote && <Callout kind="note">{form.openedNote}</Callout>}
            {edit && <Callout kind="info">You're fixing answers without reopening the case. The change and your reason go into the history.</Callout>}
            {!working && form.canClaim && <Callout kind="info">This task is waiting in a team queue. Take it to start working on it.</Callout>}
            {!working && !form.canClaim && <Callout kind="info">{form.status === 'OPEN' ? `This task is with ${form.claimedBy || form.assignee || 'someone else'}, so it is shown read-only.` : `This task is ${statusWord(form.status).toLowerCase()}, so it is shown read-only.`}</Callout>}
          </div>
        )}
      </div>

      {restored && working && !edit && (
        <div className="kept-note glass" role="status">
          <Icon.check /> <span>We brought back the answers you hadn't sent yet, last kept {ago(restored)}.</span>
          <button type="button" className="btn sm ghost" onClick={startOver}>Start over</button>
          <button type="button" className="btn sm ghost" aria-label="Hide this note" onClick={() => setRestored(null)}><Icon.x /></button>
        </div>
      )}

      {problems.length > 0 && (
        <div className="error-summary glass" ref={summary} tabIndex={-1} role="alert" aria-labelledby="es-h">
          <h2 className="h" id="es-h"><Icon.alert /> {problems.length === 1 ? 'One answer needs a look' : `${problems.length} answers need a look`}</h2>
          <ul>
            {problems.map(([k, m]) => <li key={k}><button type="button" className="link-btn" onClick={() => jump(k)}>{labels[k] && !m.startsWith(labels[k]) ? `${labels[k]}: ${m}` : m}</button></li>)}
          </ul>
        </div>
      )}

      {form.sections.length > 4 && (
        <nav className="section-nav" aria-label="Sections of this form">
          {form.sections.map((s, i) => (
            <a key={s.title + i} href={`#sec-${i}`} onClick={(e) => { e.preventDefault(); document.getElementById(`sec-${i}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' }) }}>
              <span className="mono">{String(i + 1).padStart(2, '0')}</span> {s.title}
            </a>
          ))}
        </nav>
      )}

      {form.sections.map((s, i) => (
        <section key={s.title + i} id={`sec-${i}`} className="section glass">
          <div className="section-title">
            <span className="idx">{String(i + 1).padStart(2, '0')}</span>
            <h2 className="h">{s.title}</h2>
          </div>
          {s.description && <p className="section-desc">{s.description}</p>}
          <div className={s.columns === 2 ? 'fields two' : 'fields'}>
            {s.fields.map((f) => (
              <div key={f.key} className={s.columns === 2 && (f.type === 'table' || f.type === 'long_text' || f.type === 'multi_choice') ? 'span-all' : undefined}>
                <FieldInput field={working ? f : { ...f, editable: false }} runId={runId}
                  value={f.editable && working ? answers[f.key] : f.value} error={errors[f.key]}
                  onChange={(v) => change(f.key, v)} />
              </div>
            ))}
          </div>
        </section>
      ))}

      {form.attachments.allowed && (
        <section className="section glass">
          <div className="section-title">
            <span className="idx">{String(form.sections.length + 1).padStart(2, '0')}</span>
            <h2 className="h">Attachments</h2>
            <span className="muted small mono" style={{ marginLeft: 'auto' }}>{form.attachments.files.length}/{form.attachments.maxFiles}</span>
          </div>
          {form.attachments.files.length > 0 && (
            <ul className="files">
              {form.attachments.files.map((f) => (
                <li key={f.id}>
                  <a className="file" href={api.fileUrl(f.id)}>
                    <Icon.clip /><span className="name">{f.name}</span><span className="size">{Math.ceil(f.size / 1024)} KB</span>
                  </a>
                </li>
              ))}
            </ul>
          )}
          {canAddFile ? (
            <label className={'dropzone' + (over ? ' over' : '')}
              onDragOver={(e) => { e.preventDefault(); setOver(true) }}
              onDragLeave={() => setOver(false)}
              onDrop={(e) => { e.preventDefault(); setOver(false); const f = e.dataTransfer.files?.[0]; if (f) upload(f) }}>
              <span className="icon-well">{uploading ? <Icon.spinner /> : <Icon.upload />}</span>
              <span>
                <div>{uploading ? 'Uploading…' : <>Drop a file here, or <u>browse</u></>}</div>
                <div className="muted small">Up to {form.attachments.maxMb || 25} MB</div>
              </span>
              <input type="file" onChange={(e) => { const f = e.target.files?.[0]; if (f) upload(f); e.target.value = '' }} />
            </label>
          ) : form.attachments.files.length === 0 && <p className="muted small" style={{ margin: '4px 0 16px' }}>No files were attached.</p>}
        </section>
      )}

      {mode === 'back' && b.sendBack && (
        <div className="sheet glass warn" ref={sheet} onKeyDown={(e) => { if (e.key === 'Escape') setMode('') }}>
          <div className="sheet-head">
            <span className="sheet-icon"><Icon.undo /></span>
            <div><h3 className="h" style={{ fontSize: 22 }}>{b.sendBack.label}</h3><div className="muted small">The task you pick opens again with your comment.</div></div>
          </div>
          <select className="input" value={backTo} onChange={(e) => setBackTo(e.target.value)} aria-label="Send back to">
            {b.sendBack.to.map((s) => <option key={s.key} value={s.key}>{s.number}. {s.title}</option>)}
          </select>
          <textarea autoFocus aria-label="What needs to change" placeholder={b.sendBack.commentRequired ? 'What needs to change? (required)' : 'What needs to change?'} value={note} onChange={(e) => setNote(e.target.value)} />
          <div className="sheet-actions">
            <button className="btn ghost" onClick={() => setMode('')}>Cancel</button>
            <button className="btn primary" disabled={busy} onClick={() => act(() => api.sendBack(runId, backTo, note))}>{busy ? <Icon.spinner /> : <Icon.undo />} Send back</button>
          </div>
        </div>
      )}
      {mode === 'reject' && b.reject && (
        <div className="sheet glass bad" ref={sheet} onKeyDown={(e) => { if (e.key === 'Escape') setMode('') }}>
          <div className="sheet-head">
            <span className="sheet-icon"><Icon.x /></span>
            <div><h3 className="h" style={{ fontSize: 22 }}>Reject the whole case</h3><div className="muted small">This ends the case for everyone.</div></div>
          </div>
          <textarea autoFocus aria-label="Why this is rejected" placeholder={b.reject.reasonRequired ? 'Why is this rejected? (required)' : 'Why is this rejected?'} value={note} onChange={(e) => setNote(e.target.value)} />
          <div className="sheet-actions">
            <button className="btn ghost" onClick={() => setMode('')}>Cancel</button>
            <button className="btn danger solid" disabled={busy} onClick={() => act(() => api.reject(runId, note))}>{busy ? <Icon.spinner /> : <Icon.x />} Reject case</button>
          </div>
        </div>
      )}

      {checkFailed && working && !edit && <div style={{ marginTop: 14 }}><Callout kind="note">Couldn't check the form just now, so questions that depend on your answers may not have updated. Your answers are still here.</Callout></div>}
      {message && <div style={{ marginTop: 14 }}><Callout kind="error">{message}
        {stale && <> <button type="button" className="link-btn" onClick={() => window.location.reload()}>Reload this task</button> to see where it stands now.</>}
      </Callout></div>}

      {edit ? (
        <div className="dock glass wide">
          <input className="input" aria-label="Why you are changing this (shown in the history)" placeholder="Why are you changing this? (shown in the history)" value={note} onChange={(e) => setNote(e.target.value)} />
          <button className="btn ghost" onClick={() => history.back()}>Cancel</button>
          <button className="btn primary" disabled={busy} onClick={() => act(() => api.edit(runId, onlyShown(), note))}>{busy ? <Icon.spinner /> : <Icon.check />} Save changes</button>
        </div>
      ) : working ? (
        <div className="dock glass">
          {b.sendBack && <button className={'btn' + (mode === 'back' ? ' on' : '')} disabled={busy} onClick={() => toggle('back')}><Icon.undo /> {b.sendBack.label}</button>}
          {b.reject && <button className={'btn danger' + (mode === 'reject' ? ' on' : '')} disabled={busy} onClick={() => toggle('reject')}><Icon.x /> {b.reject.label}</button>}
          <span className="spacer" />
          <span className="dock-hint" aria-live="polite"><span className="req" /> {requiredFields.length ? `${requiredDone} of ${requiredFields.length} required answered` : 'Required'}</span>
          <span className={'dock-hint kept' + (keepFailed ? ' failed' : '')} title={keepFailed ? 'Your answers are still on this screen; they will be kept once the connection is back.' : 'Answers you type are kept, so you can come back to this task later.'}>
            {keepFailed ? "Couldn't keep a copy" : keptAt ? `Kept ${new Date(keptAt).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' })}` : ''}
          </span>
          <button className="btn primary" disabled={busy} onClick={() => act(() => api.submit(runId, onlyShown()))}>
            {b.submit} {busy ? <Icon.spinner /> : <Icon.arrow />}
          </button>
        </div>
      ) : null}
    </div>
  )
}
