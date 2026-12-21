import { useEffect, useState } from 'react'
import { api, Section } from '../api'
import FieldInput from '../FieldInput'
import { Callout, Icon, Skeleton } from '../ui'
import { Draft } from './model'

type Preview = {
  taskKey: string; number: number | null; title: string; description: string | null; assignee: string
  sections: Section[]; hiddenSections: number; submitLabel: string | null; returnLabel: string | null; rejectLabel: string | null
  attachments: boolean; maxFiles: number
}

// A step's form from the unpublished draft, the way the person doing it will see it. You can type
// into it to get a feel for it; nothing is saved and nobody is told.
export default function FormPreview({ draft, steps, first, onClose }: {
  draft: Draft; steps: { key: string; title: string }[]; first: string; onClose: () => void
}) {
  const [task, setTask] = useState(first)
  const [view, setView] = useState<Preview | null>(null)
  const [answers, setAnswers] = useState<Record<string, unknown>>({})
  const [error, setError] = useState('')

  useEffect(() => {
    setView(null)
    setError('')
    setAnswers({})
    api.previewDesign(Object.entries(draft).map(([path, content]) => ({ path, content })), task)
      .then((v) => setView(v as Preview)).catch((e) => setError(e.message))
  }, [task])

  const at = steps.findIndex((s) => s.key === task)

  return (
    <div className="report-scrim" onClick={(e) => { if (e.target === e.currentTarget) onClose() }} onKeyDown={(e) => { if (e.key === 'Escape') onClose() }}>
      <aside className="report glass preview-sheet" role="dialog" aria-modal="true" aria-label="Preview the form">
        <div className="insp-head">
          <div style={{ minWidth: 0 }}>
            <div className="eyebrow">Preview · not published yet</div>
            <h2 className="h insp-title">{view?.title || steps[at]?.title || task}</h2>
          </div>
          <button className="d-icon" onClick={onClose} aria-label="Close"><Icon.x /></button>
        </div>
        <div className="insp-body">
          <div className="preview-nav">
            <button className="btn sm ghost" disabled={at <= 0} onClick={() => setTask(steps[at - 1].key)}><Icon.back /> Previous step</button>
            <select className="input sm" value={task} onChange={(e) => setTask(e.target.value)} aria-label="Step to preview">
              {steps.map((s, i) => <option key={s.key} value={s.key}>{i + 1}. {s.title}</option>)}
            </select>
            <button className="btn sm ghost" disabled={at < 0 || at >= steps.length - 1} onClick={() => setTask(steps[at + 1].key)}>Next step <Icon.arrow /></button>
          </div>
          {error && <Callout kind="error">{error}</Callout>}
          {!view && !error && <Skeleton rows={5} />}
          {view && (
            <>
              <Callout kind="note">This is what someone in <b>{view.assignee}</b> sees. Try typing in it; nothing is saved.
                {view.hiddenSections > 0 && <> {view.hiddenSections} more {view.hiddenSections === 1 ? 'section shows' : 'sections show'} only after certain answers, or only to certain teams.</>}</Callout>
              {view.description && <p className="section-desc">{view.description}</p>}
              {view.sections.length === 0 && <div className="d-hint">This step has no questions yet. Add some in the step's Form tab.</div>}
              {view.sections.map((s, i) => (
                <section key={s.title + i} className="section glass preview-section">
                  <div className="section-title">
                    <span className="idx">{String(i + 1).padStart(2, '0')}</span>
                    <h3 className="h">{s.title}</h3>
                  </div>
                  {s.description && <p className="section-desc">{s.description}</p>}
                  <div className={s.columns === 2 ? 'fields two' : 'fields'}>
                    {s.fields.map((f) => (
                      <div key={f.key} className={s.columns === 2 && (f.type === 'table' || f.type === 'long_text' || f.type === 'multi_choice') ? 'span-all' : undefined}>
                        <FieldInput field={f.type === 'file' ? { ...f, editable: false } : f} runId="" value={f.editable ? answers[f.key] : f.value}
                          onChange={(v) => setAnswers((a) => ({ ...a, [f.key]: v }))} />
                      </div>
                    ))}
                  </div>
                </section>
              ))}
              {view.attachments && <div className="muted small">People can also attach up to {view.maxFiles} {view.maxFiles === 1 ? 'file' : 'files'}.</div>}
              <div className="preview-buttons" aria-label="Buttons on this step">
                <span className="btn primary" aria-disabled="true">{view.submitLabel || 'Submit'}</span>
                {view.returnLabel && <span className="btn" aria-disabled="true">{view.returnLabel}</span>}
                {view.rejectLabel && <span className="btn danger" aria-disabled="true">{view.rejectLabel}</span>}
              </div>
            </>
          )}
        </div>
      </aside>
    </div>
  )
}
