import { Field } from './api'
import { Icon } from './ui'

// Draws one field. What kind of box to show comes from the field's type in the app files.
export default function FieldInput({ field, value, error, onChange }: {
  field: Field; value: unknown; error?: string; onChange: (v: unknown) => void
}) {
  const id = 'f-' + field.key
  const label = (
    <label htmlFor={id}>
      {field.label}
      {field.required && field.editable && <span className="req" title="Required" aria-label="required" />}
    </label>
  )
  if (!field.editable) {
    const empty = value === null || value === undefined || value === ''
    return (
      <div className="field readonly">
        {label}
        <div className={'value' + (empty ? ' empty' : '')}>{show(field, value)}</div>
      </div>
    )
  }
  const text = value === null || value === undefined ? '' : String(value)
  let input
  switch (field.type) {
    case 'long_text':
      input = <textarea id={id} rows={4} value={text} onChange={(e) => onChange(e.target.value)} />
      break
    case 'number':
    case 'money':
      input = <input id={id} type="number" inputMode="decimal" value={text} onChange={(e) => onChange(e.target.value === '' ? null : Number(e.target.value))} />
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
    default:
      input = <input id={id} type="text" value={text} onChange={(e) => onChange(e.target.value)} />
  }
  return (
    <div className={'field' + (error ? ' has-error' : '')}>
      {label}
      {input}
      {field.help && <div className="help">{field.help}</div>}
      {error && <div className="field-error"><Icon.alert />{error}</div>}
    </div>
  )
}

function show(field: Field, value: unknown) {
  if (value === null || value === undefined || value === '') return 'Not filled in'
  if (field.type === 'yes_no') return value ? 'Yes' : 'No'
  if (field.type === 'money' || field.type === 'number') return <span className="mono">{Number(value).toLocaleString()}</span>
  if (field.type === 'date') {
    const [y, m, d] = String(value).split('-').map(Number)
    return y && m && d ? new Date(y, m - 1, d).toLocaleDateString(undefined, { dateStyle: 'long' }) : String(value)
  }
  return String(value)
}
