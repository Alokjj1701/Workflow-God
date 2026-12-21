import { useEffect, useState } from 'react'
import { api, DesignFile, WorkflowFile } from '../api'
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
  const [imported, setImported] = useState<WorkflowFile | null>(null)
  useEffect(() => { api.designTemplates().then(setTemplates).catch((e) => setError(e.message)) }, [])

  const create = async () => {
    setBusy(true)
    setError('')
    try {
      const apps = template === 'import'
        ? await api.createDesignApp(name.trim(), description.trim(), 'import', imported?.files as DesignFile[])
        : await api.createDesignApp(name.trim(), description.trim(), template)
      haptic('success')
      onDone(apps.find((a) => a.selected)?.key || '')
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  // A workflow file downloaded from another Workflow God (Workflows → Download).
  const readFile = async (f: File | undefined) => {
    if (!f) return
    setError('')
    try {
      if (f.size > 5_000_000) throw new Error('That file is too big to be a workflow.')
      const data = JSON.parse(await f.text()) as WorkflowFile
      if (data.format !== 'workflow-god/workflow-1' || !Array.isArray(data.files)) throw new Error("That isn't a workflow file. Download one from Workflows on the other server.")
      setImported(data)
      setTemplate('import')
      if (!name.trim()) setName(data.name)
      setStep(2)
    } catch (e) {
      setError(e instanceof SyntaxError ? "That isn't a workflow file. Download one from Workflows on the other server." : (e as Error).message)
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
            <label className={'start-tile' + (template === 'import' ? ' on' : '')}>
              <span className="icon-well"><Icon.upload /></span>
              <span><div className="row-title">Bring in from a file</div><div className="row-sub clamp-2">A workflow downloaded from another Workflow God, such as your test server.</div></span>
              <input type="file" accept=".json,application/json" className="sr-only" aria-label="Pick a workflow file" onChange={(e) => { readFile(e.target.files?.[0]); e.target.value = '' }} />
            </label>
          </div>
        ) : (
          <>
            <div className="field"><label htmlFor="nw-name">Name</label>
              <input id="nw-name" className="input" autoFocus maxLength={60} value={name} placeholder="e.g. Laptop requests" onChange={(e) => setName(e.target.value)} />
              <div className="help">What people pick when they start one. You can change it later.</div></div>
            <div className="field"><label htmlFor="nw-desc">What it's for <span className="muted small">(optional)</span></label>
              <textarea id="nw-desc" className="input" rows={2} maxLength={300} value={description} placeholder="One sentence, shown under the name" onChange={(e) => setDescription(e.target.value)} /></div>
            {template === 'import' && imported && <p className="small">From the file: {imported.name}, version {imported.version}, {imported.files.length} files. It's checked before it's made.</p>}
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
