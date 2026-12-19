import { useState } from 'react'
import { api, Field } from './api'
import { Icon, haptic } from './ui'

type FileRef = { id: string; name: string; size?: number }
type Row = Record<string, unknown>

// Draws one field. What kind of box to show comes from the field's type in the app files.
// `runId` lets file questions upload; `bare` draws just the box, for a cell in a grid.
export default function FieldInput({ field, value, error, onChange, runId, bare }: {
  field: Field; value: unknown; error?: string; onChange: (v: unknown) => void; runId?: string; bare?: boolean
}) {
  const id = 'f-' + field.key
  const label = bare ? null : (
    <label htmlFor={id}>
      {field.label}
      {field.required && field.editable && <span className="req" title="Required" aria-label="required" />}
    </label>
  )
  if (field.type === 'table') return <TableField field={field} value={value} error={error} onChange={onChange} runId={runId} />
  if (!field.editable) {
    const empty = isEmpty(value)
    if (bare) return <div className={'cell-value' + (empty ? ' empty' : '')}>{show(field, value)}</div>
    return (
      <div className="field readonly">
        {label}
        <div className={'value' + (empty ? ' empty' : '')}>{show(field, value)}</div>
      </div>
    )
  }
  const text = value === null || value === undefined ? '' : String(value)
  const placeholder = field.example !== null && field.example !== undefined && typeof field.example !== 'object' ? 'e.g. ' + String(field.example) : undefined
  const max = field.limits?.maxLength ?? undefined
  let input
  switch (field.type) {
    case 'long_text':
      input = (
        <>
          <textarea id={id} rows={bare ? 2 : 5} value={text} maxLength={max} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} />
          {!bare && max && text.length > max * 0.6 && <div className="counter mono">{text.length}/{max}</div>}
        </>
      )
      break
    case 'number':
    case 'money':
      input = (
        <span className={field.type === 'money' && !bare ? 'money' : undefined}>
          {field.type === 'money' && !bare && <span className="unit">₹</span>}
          <input id={id} type="number" inputMode="decimal" value={text} placeholder={placeholder}
            min={field.limits?.min ?? undefined} max={field.limits?.max ?? undefined}
            onChange={(e) => onChange(e.target.value === '' ? null : Number(e.target.value))} />
        </span>
      )
      break
    case 'date':
      input = <input id={id} type="date" value={text} onChange={(e) => onChange(e.target.value || null)} />
      break
    case 'choice':
      input = (
        <select id={id} value={text} onChange={(e) => onChange(e.target.value || null)}>
          <option value="">Choose…</option>
          {field.options.map((o) => <option key={o} value={o}>{o}</option>)}
        </select>
      )
      break
    case 'multi_choice': {
      const picked = Array.isArray(value) ? (value as string[]) : []
      input = (
        <div className="multi" id={id} role="group" aria-label={field.label}>
          {field.options.map((o) => {
            const on = picked.includes(o)
            return (
              <button key={o} type="button" className={'multi-opt' + (on ? ' on' : '')} aria-pressed={on}
                onClick={() => onChange(on ? picked.filter((x) => x !== o) : field.options.filter((x) => x === o || picked.includes(x)))}>
                <span className="multi-box">{on && <Icon.check />}</span>{o}
              </button>
            )
          })}
        </div>
      )
      break
    }
    case 'yes_no':
      input = (
        <div className="segmented" id={id} role="group" data-v={value === true ? 'true' : value === false ? 'false' : 'none'}>
          <span className="thumb" />
          {([['Yes', true], ['No', false]] as const).map(([l, v]) => (
            <button key={l} type="button" aria-pressed={value === v} onClick={() => onChange(v)}>{l}</button>
          ))}
        </div>
      )
      break
    case 'file':
      input = <FileField field={field} value={value} onChange={onChange} runId={runId} compact={bare} />
      break
    default:
      input = <input id={id} type="text" value={text} maxLength={max} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} />
  }
  if (bare) return <div className={'cell-input' + (error ? ' has-error' : '')}>{input}</div>
  return (
    <div className={'field' + (error ? ' has-error' : '')}>
      {label}
      {input}
      {field.help && <div className="help">{field.help}</div>}
      {error && <div className="field-error"><Icon.alert />{error}</div>}
    </div>
  )
}

// ── Files ────────────────────────────────────────────────────────────────────
function FileField({ field, value, onChange, runId, compact }: { field: Field; value: unknown; onChange: (v: unknown) => void; runId?: string; compact?: boolean }) {
  const files = (Array.isArray(value) ? value : []) as FileRef[]
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState('')
  const max = field.limits?.maxFiles ?? 10
  const add = async (list: FileList | null) => {
    if (!list || !runId) return
    setBusy(true)
    setProblem('')
    try {
      const next = [...files]
      for (const f of Array.from(list).slice(0, Math.max(0, max - files.length))) {
        const up = await api.uploadTo(runId, field.key, f)
        next.push({ id: up.id, name: up.name, size: up.size })
      }
      onChange(next)
      haptic('success')
    } catch (e) {
      haptic('warn')
      setProblem((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <div className={'file-field' + (compact ? ' compact' : '')}>
      {files.map((f) => (
        <span key={f.id} className="file-chip">
          <a href={api.fileUrl(f.id)} target="_blank" rel="noreferrer"><Icon.clip />{f.name}</a>
          <button type="button" aria-label={'Remove ' + f.name} onClick={() => onChange(files.filter((x) => x.id !== f.id))}><Icon.x /></button>
        </span>
      ))}
      {files.length < max && (
        <label className={'file-add' + (busy ? ' busy' : '')}>
          {busy ? <Icon.spinner /> : <Icon.upload />}
          <span>{busy ? 'Uploading…' : compact ? 'Add' : files.length ? 'Add another file' : 'Upload a file'}</span>
          <input type="file" multiple={max - files.length > 1} disabled={busy || !runId} onChange={(e) => { add(e.target.files); e.target.value = '' }} />
        </label>
      )}
      {problem && <div className="field-error"><Icon.alert />{problem}</div>}
    </div>
  )
}

// ── Editable grid ────────────────────────────────────────────────────────────
function TableField({ field, value, error, onChange, runId }: { field: Field; value: unknown; error?: string; onChange: (v: unknown) => void; runId?: string }) {
  const rows = (Array.isArray(value) ? value : []) as Row[]
  const cols = field.columns
  const maxRows = field.limits?.maxRows ?? 50
  const setCell = (i: number, key: string, v: unknown) => onChange(rows.map((r, j) => (j === i ? { ...r, [key]: v } : r)))
  const addRow = () => { onChange([...rows, {}]); haptic('tap') }
  const removeRow = (i: number) => onChange(rows.filter((_, j) => j !== i))
  const move = (i: number, d: number) => {
    const next = [...rows]
    const [r] = next.splice(i, 1)
    next.splice(i + d, 0, r)
    onChange(next)
  }
  return (
    <div className={'field grid-field' + (error ? ' has-error' : '')}>
      <label>
        {field.label}
        {field.required && field.editable && <span className="req" title="Required" aria-label="required" />}
        <span className="muted small mono grid-count">{rows.length}{field.limits?.maxRows ? `/${field.limits.maxRows}` : ''} {rows.length === 1 ? 'row' : 'rows'}</span>
      </label>
      {field.help && <div className="help" style={{ marginTop: 0, marginBottom: 10 }}>{field.help}</div>}
      <div className="grid-scroll">
        <table className="grid">
          <thead>
            <tr>
              <th className="grid-n">#</th>
              {cols.map((c) => <th key={c.key} className={c.editable ? undefined : 'result'}>{c.label}{c.required && field.editable && <span className="req" />}</th>)}
              {field.editable && <th className="grid-actions" aria-label="Row actions" />}
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 && (
              <tr><td className="grid-empty muted small" colSpan={cols.length + 2}>{field.editable ? 'No rows yet. Add the first one below.' : 'No rows.'}</td></tr>
            )}
            {rows.map((r, i) => (
              <tr key={i}>
                <td className="grid-n mono">{i + 1}</td>
                {cols.map((c) => (
                  <td key={c.key} className={c.editable && field.editable ? undefined : 'result'}>
                    <FieldInput bare field={{ ...c, editable: c.editable && field.editable }} value={r[c.key]} runId={runId} onChange={(v) => setCell(i, c.key, v)} />
                  </td>
                ))}
                {field.editable && (
                  <td className="grid-actions">
                    <button type="button" className="d-icon" title="Move up" disabled={i === 0} onClick={() => move(i, -1)}><Icon.up /></button>
                    <button type="button" className="d-icon" title="Move down" disabled={i === rows.length - 1} onClick={() => move(i, 1)}><Icon.down /></button>
                    <button type="button" className="d-icon" title="Remove row" onClick={() => removeRow(i)}><Icon.trash /></button>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {field.editable && rows.length < maxRows && <button type="button" className="btn sm grid-add" onClick={addRow}><Icon.plus /> Add a row</button>}
      {error && <div className="field-error"><Icon.alert />{error}</div>}
    </div>
  )
}

function isEmpty(v: unknown) {
  return v === null || v === undefined || v === '' || (Array.isArray(v) && v.length === 0)
}

export function show(field: Field | { type: string }, value: unknown): React.ReactNode {
  if (isEmpty(value)) return 'Not filled in'
  if (field.type === 'yes_no') return value ? 'Yes' : 'No'
  if (field.type === 'money' || field.type === 'number') return <span className="mono">{Number(value).toLocaleString()}</span>
  if (field.type === 'date') {
    const [y, m, d] = String(value).split('-').map(Number)
    return y && m && d ? new Date(y, m - 1, d).toLocaleDateString(undefined, { dateStyle: 'long' }) : String(value)
  }
  if (field.type === 'multi_choice' && Array.isArray(value)) return <span className="multi-read">{value.map((v) => <span key={String(v)} className="tag">{String(v)}</span>)}</span>
  if (field.type === 'file' && Array.isArray(value)) {
    return <span className="file-field">{(value as FileRef[]).map((f) => <a key={f.id} className="file-chip" href={api.fileUrl(f.id)} target="_blank" rel="noreferrer"><Icon.clip />{f.name}</a>)}</span>
  }
  return String(value)
}
