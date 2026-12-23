import { useRef, useState } from 'react'
import { api, Field } from './api'
import { Icon, haptic } from './ui'
import { currency, currencySign, formatMoney } from './money'
import { GridPager, GridTools, SortHeader, downloadCsv, errorRow, totals, useGridView } from './grid'

type FileRef = { id: string; name: string; size?: number }
type Row = Record<string, unknown>

// Draws one field. What kind of box to show comes from the field's type in the app files.
// `runId` lets file questions upload; `bare` draws just the box, for a cell in a grid.
// `cellLabel` and `cellId` name a box inside a grid row, where there is no visible label of its own.
export default function FieldInput({ field, value, error, onChange, runId, bare, cellLabel, cellId }: {
  field: Field; value: unknown; error?: string; onChange: (v: unknown) => void; runId?: string; bare?: boolean; cellLabel?: string; cellId?: string
}) {
  const id = cellId || 'f-' + field.key
  const required = field.required && field.editable
  const label = bare ? null : (
    <label htmlFor={id} id={id + '-label'}>
      {field.label}
      {required && <><span className="req" title="Required" aria-hidden="true" /><span className="sr-only"> (required)</span></>}
    </label>
  )
  // Ties the box to its help text and error for screen readers, and marks it required or wrong.
  const described = [field.help && !bare ? id + '-help' : '', error ? id + '-error' : ''].filter(Boolean).join(' ') || undefined
  const a11y = {
    id,
    'aria-required': required || undefined,
    'aria-invalid': error ? true : undefined,
    'aria-describedby': described,
    'aria-label': bare ? cellLabel || field.label : undefined,
  }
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
          <textarea {...a11y} rows={bare ? 2 : 5} value={text} maxLength={max} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} />
          {!bare && max && text.length > max * 0.6 && <div className="counter mono">{text.length}/{max}</div>}
        </>
      )
      break
    case 'number':
    case 'money':
      input = (
        <span className={field.type === 'money' && !bare ? 'money' : undefined} style={field.type === 'money' && !bare ? { '--unit-ch': currencySign().length } as React.CSSProperties : undefined}>
          {field.type === 'money' && !bare && <span className="unit" title={currency()}>{currencySign()}</span>}
          <input {...a11y} type="number" inputMode="decimal" value={text} placeholder={placeholder}
            min={field.limits?.min ?? undefined} max={field.limits?.max ?? undefined}
            onChange={(e) => onChange(e.target.value === '' ? null : Number(e.target.value))} />
        </span>
      )
      break
    case 'date':
      input = <input {...a11y} type="date" value={text} onChange={(e) => onChange(e.target.value || null)} />
      break
    case 'choice':
      input = (
        <select {...a11y} value={text} onChange={(e) => onChange(e.target.value || null)}>
          <option value="">Choose…</option>
          {field.options.map((o) => <option key={o} value={o}>{o}</option>)}
          {text && !field.options.includes(text) && <option value={text}>{text} (no longer offered)</option>}
        </select>
      )
      break
    case 'multi_choice': {
      const picked = Array.isArray(value) ? (value as string[]) : []
      input = (
        <div className="multi" id={id} role="group" aria-label={bare ? cellLabel || field.label : undefined} aria-labelledby={bare ? undefined : id + '-label'}
          aria-describedby={described}>
          {[...field.options, ...picked.filter((p) => !field.options.includes(p))].map((o) => {
            const on = picked.includes(o)
            return (
              <button key={o} type="button" className={'multi-opt' + (on ? ' on' : '')} aria-pressed={on}
                onClick={() => onChange(on ? picked.filter((x) => x !== o) : field.options.filter((x) => x === o || picked.includes(x)))}>
                <span className="multi-box">{on && <Icon.check />}</span>{o}{!field.options.includes(o) && <span className="muted small"> (no longer offered)</span>}
              </button>
            )
          })}
        </div>
      )
      break
    }
    case 'yes_no':
      input = (
        <div className="segmented" id={id} role="group" aria-label={bare ? cellLabel || field.label : undefined} aria-labelledby={bare ? undefined : id + '-label'}
          aria-describedby={described} data-v={value === true ? 'true' : value === false ? 'false' : 'none'}>
          <span className="thumb" />
          {([['Yes', true], ['No', false]] as const).map(([l, v]) => (
            <button key={l} type="button" aria-pressed={value === v} onClick={() => onChange(v)}>{l}</button>
          ))}
        </div>
      )
      break
    case 'file':
      input = <FileField field={field} value={value} onChange={onChange} runId={runId} compact={bare} label={bare ? cellLabel || field.label : field.label} />
      break
    default:
      input = <input {...a11y} type="text" value={text} maxLength={max} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} />
  }
  if (bare) return <div className={'cell-input' + (error ? ' has-error' : '')}>{input}{error && <span className="sr-only" id={id + '-error'}>{error}</span>}</div>
  return (
    <div className={'field' + (error ? ' has-error' : '')}>
      {label}
      {input}
      {field.help && <div className="help" id={id + '-help'}>{field.help}</div>}
      {error && <div className="field-error" id={id + '-error'}><Icon.alert />{error}</div>}
    </div>
  )
}

// ── Files ────────────────────────────────────────────────────────────────────
function FileField({ field, value, onChange, runId, compact, label }: { field: Field; value: unknown; onChange: (v: unknown) => void; runId?: string; compact?: boolean; label: string }) {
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
          <input type="file" aria-label={'Upload a file for ' + label} multiple={max - files.length > 1} disabled={busy || !runId} onChange={(e) => { add(e.target.files); e.target.value = '' }} />
        </label>
      )}
      {problem && <div className="field-error" role="alert"><Icon.alert />{problem}</div>}
      <span className="sr-only" aria-live="polite">{busy ? 'Uploading' : ''}</span>
    </div>
  )
}

// ── Tables ───────────────────────────────────────────────────────────────────
// Columns, their types and limits come from the workflow, so a table changes with its version.
// Big tables get pages, a find box and sorting; sorting and finding never change the saved order.
function TableField({ field, value, error, onChange, runId }: { field: Field; value: unknown; error?: string; onChange: (v: unknown) => void; runId?: string }) {
  const rows = (Array.isArray(value) ? value : []) as Row[]
  const cols = field.columns
  const editable = field.editable
  const maxRows = field.limits?.maxRows ?? 500
  const minRows = field.limits?.minRows ?? (field.required ? 1 : 0)
  // Each row keeps a key of its own while it's on screen, so moving and removing rows never mixes up boxes.
  const keys = useRef<number[]>([])
  const nextKey = useRef(1)
  while (keys.current.length < rows.length) keys.current.push(nextKey.current++)
  if (keys.current.length > rows.length) keys.current = keys.current.slice(0, rows.length)
  const badRow = errorRow(error)
  const [focusRow, setFocusRow] = useState<number | null>(null)
  const view = useGridView(rows, cols, focusRow ?? badRow)
  const [removed, setRemoved] = useState<{ row: Row; index: number; key: number } | null>(null)
  const sum = totals(rows, cols)

  const setCell = (i: number, key: string, v: unknown) => onChange(rows.map((r, j) => (j === i ? { ...r, [key]: v } : r)))
  const addRow = () => {
    keys.current = [...keys.current, nextKey.current++]
    onChange([...rows, {}])
    setFocusRow(rows.length)
    view.setFind('')
    haptic('tap')
    window.setTimeout(() => {
      const box = document.querySelector<HTMLElement>(`#f-${field.key}-${rows.length}-${cols.find((c) => c.editable)?.key} input, #f-${field.key}-${rows.length}-${cols.find((c) => c.editable)?.key}`)
      box?.focus()
    }, 60)
  }
  const removeRow = (i: number) => {
    setRemoved({ row: rows[i], index: i, key: keys.current[i] })
    keys.current = keys.current.filter((_, j) => j !== i)
    onChange(rows.filter((_, j) => j !== i))
  }
  const undo = () => {
    if (!removed) return
    const at = Math.min(removed.index, rows.length)
    keys.current = [...keys.current.slice(0, at), removed.key, ...keys.current.slice(at)]
    onChange([...rows.slice(0, at), removed.row, ...rows.slice(at)])
    setRemoved(null)
  }
  const move = (i: number, d: number) => {
    const next = [...rows]
    const [r] = next.splice(i, 1)
    next.splice(i + d, 0, r)
    const k = [...keys.current]
    const [kk] = k.splice(i, 1)
    k.splice(i + d, 0, kk)
    keys.current = k
    onChange(next)
  }
  const reordered = !!view.sort || view.filtered

  return (
    <div className={'field grid-field' + (error ? ' has-error' : '')}>
      <label id={`f-${field.key}-label`}>
        {field.label}
        {field.required && editable && <><span className="req" title="Required" aria-hidden="true" /><span className="sr-only"> (required)</span></>}
        <span className="muted small mono grid-count">{rows.length}{field.limits?.maxRows ? `/${field.limits.maxRows}` : ''} {rows.length === 1 ? 'row' : 'rows'}</span>
      </label>
      {field.help && <div className="help" style={{ marginTop: 0, marginBottom: 10 }}>{field.help}</div>}
      <GridTools label={field.label} total={rows.length} view={view} csv={!editable ? () => downloadCsv(field.label, rows, cols) : undefined} />
      <div className="grid-scroll">
        <table className={'grid' + (editable ? '' : ' read')} aria-labelledby={`f-${field.key}-label`}>
          <thead>
            <tr>
              <th scope="col" className="grid-n"><span aria-hidden="true">#</span><span className="sr-only">Row</span></th>
              {cols.map((c) => (
                <SortHeader key={c.key} col={c} sort={view.sort} onSort={view.toggleSort} className={c.editable ? undefined : 'result'}>
                  {c.required && editable && <><span className="req" aria-hidden="true" /><span className="sr-only"> (required)</span></>}
                </SortHeader>
              ))}
              {editable && <th scope="col" className="grid-actions"><span className="sr-only">Row actions</span></th>}
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 && (
              <tr><td className="grid-empty muted small" colSpan={cols.length + 2}>{editable ? 'No rows yet. Add the first one below.' : 'No rows.'}</td></tr>
            )}
            {rows.length > 0 && view.items.length === 0 && (
              <tr><td className="grid-empty muted small" colSpan={cols.length + 2}>No rows match “{view.find.trim()}”.</td></tr>
            )}
            {view.shown.map(({ row: r, index: i }) => (
              <tr key={keys.current[i]} className={badRow === i ? 'row-error' : undefined}>
                <td className="grid-n mono">{i + 1}</td>
                {cols.map((c) => (
                  <td key={c.key} className={c.editable && editable ? undefined : 'result'}>
                    <FieldInput bare field={{ ...c, editable: c.editable && editable }} value={r[c.key]} runId={runId} onChange={(v) => setCell(i, c.key, v)}
                      cellLabel={`${c.label}, row ${i + 1}`} cellId={`f-${field.key}-${i}-${c.key}`} />
                  </td>
                ))}
                {editable && (
                  <td className="grid-actions">
                    <button type="button" className="d-icon" title={reordered ? 'Show the original order to move rows' : 'Move up'} aria-label={`Move row ${i + 1} up`} disabled={reordered || i === 0} onClick={() => move(i, -1)}><Icon.up /></button>
                    <button type="button" className="d-icon" title={reordered ? 'Show the original order to move rows' : 'Move down'} aria-label={`Move row ${i + 1} down`} disabled={reordered || i === rows.length - 1} onClick={() => move(i, 1)}><Icon.down /></button>
                    <button type="button" className="d-icon" title="Remove row" aria-label={`Remove row ${i + 1}`} onClick={() => removeRow(i)}><Icon.trash /></button>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
          {sum && (
            <tfoot>
              <tr>
                <th scope="row" className="grid-n"><span className="sr-only">Total</span><span aria-hidden="true">Σ</span></th>
                {cols.map((c) => <td key={c.key} className="grid-total mono">{c.key in sum ? (c.type === 'money' ? formatMoney(sum[c.key]) : sum[c.key].toLocaleString()) : ''}</td>)}
                {editable && <td />}
              </tr>
            </tfoot>
          )}
        </table>
      </div>
      <GridPager view={view} label={field.label} />
      {removed && editable && (
        <div className="grid-undo" role="status">Row {removed.index + 1} removed. <button type="button" className="btn ghost sm" onClick={undo}><Icon.undo /> Undo</button></div>
      )}
      {editable && (rows.length < maxRows
        ? <button type="button" className="btn sm grid-add" onClick={addRow}><Icon.plus /> Add a row<span className="sr-only"> to {field.label}</span></button>
        : <div className="muted small">This table takes up to {maxRows} rows.</div>)}
      {editable && minRows > 0 && rows.length < minRows && <div className="help">Add at least {minRows} {minRows === 1 ? 'row' : 'rows'}.</div>}
      {error && <div className="field-error" role="alert"><Icon.alert />{error}</div>}
    </div>
  )
}

/** A table of answers to read, as on the case page: find, sort, pages, totals and CSV. */
export function ReadTable({ label, columns, rows }: { label: string; columns: { key: string; label: string; type: string }[]; rows: Row[] }) {
  const field = { key: 'read-' + label.toLowerCase().replace(/\W+/g, '-'), label, type: 'table', help: null, options: [], required: false, editable: false, value: rows,
    columns: columns.map((c) => ({ ...c, help: null, options: [], required: false, editable: false, value: null, columns: [], limits: null, example: null })),
    limits: null, example: null } as Field
  return <TableField field={field} value={rows} onChange={() => {}} />
}

function isEmpty(v: unknown) {
  return v === null || v === undefined || v === '' || (Array.isArray(v) && v.length === 0)
}

export function show(field: Field | { type: string }, value: unknown): React.ReactNode {
  if (isEmpty(value)) return 'Not filled in'
  if (field.type === 'yes_no') return value ? 'Yes' : 'No'
  if (field.type === 'money') return <span className="mono">{formatMoney(Number(value))}</span>
  if (field.type === 'number') return <span className="mono">{Number(value).toLocaleString()}</span>
  if (field.type === 'date') {
    const [y, m, d] = String(value).split('-').map(Number)
    return y && m && d ? new Date(y, m - 1, d).toLocaleDateString(undefined, { dateStyle: 'long' }) : String(value)
  }
  if (field.type === 'multi_choice' && Array.isArray(value)) return <span className="multi-read">{value.map((v) => <span key={String(v)} className="tag">{String(v)}</span>)}</span>
  if (field.type === 'table' && Array.isArray(value)) return `${value.length} ${value.length === 1 ? 'row' : 'rows'}`
  if (typeof value === 'object' && !Array.isArray(value)) return JSON.stringify(value)
  if (field.type === 'file' && Array.isArray(value)) {
    return <span className="file-field">{(value as FileRef[]).map((f) => <a key={f.id} className="file-chip" href={api.fileUrl(f.id)} target="_blank" rel="noreferrer"><Icon.clip />{f.name}</a>)}</span>
  }
  return String(value)
}
