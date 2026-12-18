import { useEffect, useRef, useState } from 'react'
import { api, ApiError, statusWord, FormView } from './api'
import { go } from './App'
import FieldInput from './FieldInput'

// One task's form. The server decides what is shown, required or locked; this page draws it
// and asks the server again as answers change, so conditions update while someone types.
export default function TaskPage({ runId, edit }: { runId: string; edit: boolean }) {
  const [form, setForm] = useState<FormView | null>(null)
  const [answers, setAnswers] = useState<Record<string, unknown>>({})
  const [errors, setErrors] = useState<Record<string, string>>({})
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const [mode, setMode] = useState<'' | 'back' | 'reject'>('')
  const [backTo, setBackTo] = useState('')
  const [note, setNote] = useState('')
  const timer = useRef<number>()

  useEffect(() => {
    api.form(runId, edit).then((f) => {
      setForm(f)
      const start: Record<string, unknown> = {}
      f.sections.forEach((s) => s.fields.forEach((fl) => { if (fl.editable) start[fl.key] = fl.value }))
      setAnswers(start)
      if (f.buttons.sendBack?.to.length) setBackTo(f.buttons.sendBack.to[0].key)
    }).catch((e) => setMessage(e.message))
  }, [runId, edit])

  const change = (key: string, v: unknown) => {
    const next = { ...answers, [key]: v }
    setAnswers(next)
    setErrors((e) => ({ ...e, [key]: '' }))
    if (edit) return
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(() => {
      api.draft(runId, next).then((f) => setForm(f)).catch(() => {})
    }, 300)
  }

  const act = async (fn: () => Promise<{ id: string }>) => {
    setBusy(true)
    setMessage('')
    try {
      const c = await fn()
      go(`/cases/${c.id}`)
    } catch (e) {
      const err = e as ApiError
      setMessage(err.message)
      setErrors(err.fieldErrors || {})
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
    try {
      await api.upload(runId, file)
      setForm(await api.draft(runId, answers))
    } catch (e) {
      setMessage((e as Error).message)
    }
  }

  if (!form) return message ? <p className="error">{message}</p> : <p className="muted">Loading…</p>
  const working = edit || form.canWork
  const b = form.buttons

  return (
    <section className="card">
      <p className="crumbs"><a href={`#/cases/${form.caseId}`}>#{form.caseNumber} {form.caseTitle}</a></p>
      <h2>{form.taskNumber}. {form.taskTitle} {edit && <span className="pill">Editing without reopening</span>}</h2>
      {form.taskDescription && <p className="muted">{form.taskDescription}</p>}
      {form.openedNote && <p className="note">{form.openedNote}</p>}
      {!working && <p className="note">This task is {statusWord(form.status).toLowerCase()}, so it is shown read-only.</p>}

      {form.sections.map((s) => (
        <fieldset key={s.title}>
          <legend>{s.title}</legend>
          {s.fields.map((f) => (
            <FieldInput key={f.key} field={working ? f : { ...f, editable: false }}
              value={f.editable && working ? answers[f.key] : f.value} error={errors[f.key]}
              onChange={(v) => change(f.key, v)} />
          ))}
        </fieldset>
      ))}

      {form.attachments.allowed && (
        <fieldset>
          <legend>Attachments</legend>
          {form.attachments.files.length === 0 && <p className="muted">No files yet.</p>}
          <ul className="files">
            {form.attachments.files.map((f) => <li key={f.id}><a href={api.fileUrl(f.id)}>{f.name}</a> <span className="muted">({Math.ceil(f.size / 1024)} KB)</span></li>)}
          </ul>
          {working && form.attachments.files.length < form.attachments.maxFiles && (
            <input type="file" onChange={(e) => { const f = e.target.files?.[0]; if (f) upload(f); e.target.value = '' }} />
          )}
        </fieldset>
      )}

      {message && <p className="error">{message}</p>}

      {edit ? (
        <div className="actions">
          <input className="grow" placeholder="Why are you changing this? (shown in the history)" value={note} onChange={(e) => setNote(e.target.value)} />
          <button className="primary" disabled={busy} onClick={() => act(() => api.edit(runId, onlyShown(), note))}>Save changes</button>
        </div>
      ) : working && (
        <>
          <div className="actions">
            <button className="primary" disabled={busy} onClick={() => act(() => api.submit(runId, onlyShown()))}>{b.submit}</button>
            {b.sendBack && <button disabled={busy} onClick={() => setMode(mode === 'back' ? '' : 'back')}>{b.sendBack.label}</button>}
            {b.reject && <button className="danger" disabled={busy} onClick={() => setMode(mode === 'reject' ? '' : 'reject')}>{b.reject.label}</button>}
          </div>
          {mode === 'back' && b.sendBack && (
            <div className="panel">
              <label>Send back to{' '}
                <select value={backTo} onChange={(e) => setBackTo(e.target.value)}>
                  {b.sendBack.to.map((s) => <option key={s.key} value={s.key}>{s.number}. {s.title}</option>)}
                </select>
              </label>
              <textarea placeholder={b.sendBack.commentRequired ? 'What needs to change? (required)' : 'What needs to change?'} value={note} onChange={(e) => setNote(e.target.value)} />
              <button disabled={busy} onClick={() => act(() => api.sendBack(runId, backTo, note))}>Send back</button>
            </div>
          )}
          {mode === 'reject' && b.reject && (
            <div className="panel">
              <textarea placeholder={b.reject.reasonRequired ? 'Why is this rejected? (required)' : 'Why is this rejected?'} value={note} onChange={(e) => setNote(e.target.value)} />
              <button className="danger" disabled={busy} onClick={() => act(() => api.reject(runId, note))}>Reject the whole case</button>
            </div>
          )}
        </>
      )}
    </section>
  )
}
