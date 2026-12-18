import { Field } from './api'

// Draws one field. What kind of box to show comes from the field's type in the app files.
export default function FieldInput({ field, value, error, onChange }: {
  field: Field; value: unknown; error?: string; onChange: (v: unknown) => void
}) {
  const id = 'f-' + field.key
  const label = (
    <label htmlFor={id}>
      {field.label}
      {field.required && field.editable && <span className="req"> *</span>}
    </label>
  )
  if (!field.editable) {
    return (
      <div className="field readonly">
        {label}
        <div className="value">{show(field, value)}</div>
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
      input = <input id={id} type="number" value={text} onChange={(e) => onChange(e.target.value === '' ? null : Number(e.target.value))} />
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
        <div className="yesno" id={id}>
          {[['Yes', true], ['No', false]].map(([l, v]) => (
            <label key={String(l)}>
              <input type="radio" name={id} checked={value === v} onChange={() => onChange(v)} /> {l}
            </label>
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
      {error && <div className="field-error">{error}</div>}
    </div>
  )
}

function show(field: Field, value: unknown) {
  if (value === null || value === undefined || value === '') return <span className="muted">Not filled in</span>
  if (field.type === 'yes_no') return value ? 'Yes' : 'No'
  if (field.type === 'money' || field.type === 'number') return Number(value).toLocaleString()
  return String(value)
}
