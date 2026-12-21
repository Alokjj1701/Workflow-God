import { useEffect, useState } from 'react'
import { api } from '../api'
import { Callout, Icon, haptic } from '../ui'

type Template = { key: string; name: string; description: string }

// Making a new workflow in two plain steps: what to start from, then its name. It opens in the designer.
export default function NewWorkflow({ onClose, onDone }: { onClose: () => void; onDone: (key: string) => void }) {
  const [templates, setTemplates] = useState<Template[]>([])
  const [step, setStep] = useState<1 | 2>(1)
  const [template, setTemplate] = useState('blank')
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  useEffect(() => { api.designTemplates().then(setTemplates).catch((e) => setError(e.message)) }, [])

  const create = async () => {
    setBusy(true)
    setError('')
    try {
      const apps = await api.createDesignApp(name.trim(), description.trim(), template)
      haptic('success')
      onDone(apps.find((a) => a.selected)?.key || '')
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="report-scrim" onClick={(e) => { if (e.target === e.currentTarget) onClose() }} onKeyDown={(e) => { if (e.key === 'Escape') onClose() }}>
      <section className="modal glass d-pad new-workflow" role="dialog" aria-modal="true" aria-labelledby="nw-h">
        <div className="sheet-head">
          <span className="sheet-icon"><Icon.flow /></span>
          <div>
            <h3 className="h" id="nw-h" style={{ fontSize: 22 }}>New workflow</h3>
            <div className="muted small">Step {step} of 2 · {step === 1 ? 'Pick where to start' : 'Name it'}</div>
          </div>
        </div>
        <ol className="wizard-steps" aria-label="Steps">
          <li className={step === 1 ? 'on' : 'done'}>Start from</li>
          <li className={step === 2 ? 'on' : ''}>Name</li>
          <li>Build in the designer</li>
        </ol>
        {error && <Callout kind="error">{error}</Callout>}
        {step === 1 ? (
          <div className="start-grid template-grid" role="radiogroup" aria-label="Start from">
            {templates.map((t) => (
              <button key={t.key} type="button" role="radio" aria-checked={template === t.key} className={'start-tile' + (template === t.key ? ' on' : '')}
                onClick={() => setTemplate(t.key)} onDoubleClick={() => { setTemplate(t.key); if (!name.trim() && t.key.startsWith('starter:')) setName(t.name); setStep(2) }}>
                <span className="icon-well">{t.key === 'blank' ? <Icon.plus /> : t.key.startsWith('starter:') ? <Icon.flow /> : <Icon.copy />}</span>
                <span><div className="row-title">{t.name}</div>{t.description && <div className="row-sub clamp-2">{t.description}</div>}</span>
              </button>
            ))}
          </div>
        ) : (
          <>
            <div className="field"><label htmlFor="nw-name">Name</label>
              <input id="nw-name" className="input" autoFocus maxLength={60} value={name} placeholder="e.g. Laptop requests" onChange={(e) => setName(e.target.value)} />
              <div className="help">What people pick when they start one. You can change it later.</div></div>
            <div className="field"><label htmlFor="nw-desc">What it's for <span className="muted small">(optional)</span></label>
              <textarea id="nw-desc" className="input" rows={2} maxLength={300} value={description} placeholder="One sentence, shown under the name" onChange={(e) => setDescription(e.target.value)} /></div>
            <p className="muted small">It's live as soon as it's made, so people can start it. Change the steps and questions in the designer, then publish.</p>
          </>
        )}
        <div className="sheet-actions">
          <button className="btn ghost" onClick={step === 1 ? onClose : () => setStep(1)}>{step === 1 ? 'Cancel' : <><Icon.back /> Back</>}</button>
          {step === 1
            ? <button className="btn primary" disabled={!template} onClick={() => {
              const t = templates.find((x) => x.key === template)
              if (!name.trim() && t && t.key.startsWith('starter:')) setName(t.name)
              setStep(2)
            }}>Next <Icon.arrow /></button>
            : <button className="btn primary" disabled={busy || name.trim().length < 3} onClick={create}>{busy ? <Icon.spinner /> : <Icon.check />} Make the workflow</button>}
        </div>
      </section>
    </div>
  )
}
