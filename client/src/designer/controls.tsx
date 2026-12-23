import { ReactNode, useId } from 'react'
import { Icon } from '../ui'

export function Row({ label, hint, children }: { label: string; hint?: ReactNode; children: ReactNode }) {
  return (
    <div className="d-row" role="group" aria-label={label}>
      <div className="d-label" aria-hidden="true">{label}</div>
      {children}
      {hint && <div className="d-hint">{hint}</div>}
    </div>
  )
}

export function Text({ value, onChange, placeholder, mono, multiline, list }: {
  value: string | undefined; onChange: (v: string) => void; placeholder?: string; mono?: boolean; multiline?: boolean; list?: string
}) {
  const cls = 'input d-input' + (mono ? ' mono' : '')
  return multiline
    ? <textarea className={cls} rows={3} value={value ?? ''} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} />
    : <input className={cls} value={value ?? ''} placeholder={placeholder} list={list} onChange={(e) => onChange(e.target.value)} spellCheck={!mono} />
}

export function Num({ value, onChange, placeholder, min }: { value: number | undefined; onChange: (v: number | undefined) => void; placeholder?: string; min?: number }) {
  return (
    <input className="input d-input mono" type="number" min={min} value={value ?? ''} placeholder={placeholder}
      onChange={(e) => onChange(e.target.value === '' ? undefined : Number(e.target.value))} />
  )
}

export function Select({ value, onChange, options, placeholder }: {
  value: string | undefined; onChange: (v: string) => void; options: (string | [string, string])[]; placeholder?: string
}) {
  return (
    <select className="input d-input" value={value ?? ''} onChange={(e) => onChange(e.target.value)}>
      {placeholder !== undefined && <option value="">{placeholder}</option>}
      {options.map((o) => {
        const [v, l] = Array.isArray(o) ? o : [o, o]
        return <option key={v} value={v}>{l}</option>
      })}
    </select>
  )
}

export function Switch({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: ReactNode }) {
  return (
    <label className="toggle d-switch">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      <span className="track" />
      <span>{label}</span>
    </label>
  )
}

/** Pick any number of items as chips. */
export function Chips({ options, value, onChange, empty }: {
  options: { key: string; label: string; disabled?: string; locked?: string }[]; value: string[]; onChange: (v: string[]) => void; empty?: string
}) {
  if (!options.length) return <div className="d-hint">{empty || 'Nothing to pick from.'}</div>
  return (
    <div className="d-chips">
      {options.map((o) => {
        const on = value.includes(o.key)
        return (
          <button key={o.key} type="button" className={'d-chip' + (on ? ' on' : '')} disabled={(!!o.disabled && !on) || (!!o.locked && on)} title={on && o.locked ? o.locked : o.disabled}
            aria-pressed={on} onClick={() => onChange(on ? value.filter((v) => v !== o.key) : [...value, o.key])}>
            {on && <Icon.check />}{o.label}
          </button>
        )
      })}
    </div>
  )
}

/** Two or three choices as a sliding pill. */
export function Pills<T extends string>({ value, onChange, options }: { value: T; onChange: (v: T) => void; options: [T, string][] }) {
  const i = Math.max(0, options.findIndex(([v]) => v === value))
  return (
    <div className="d-pills" style={{ ['--n' as string]: options.length, ['--i' as string]: i }}>
      <span className="thumb" />
      {options.map(([v, l]) => (
        <button key={v} type="button" aria-pressed={v === value} onClick={() => onChange(v)}>{l}</button>
      ))}
    </div>
  )
}

/** A condition box that suggests field keys. */
export function Condition({ value, onChange, fields, placeholder }: {
  value: string | undefined; onChange: (v: string) => void; fields: string[]; placeholder?: string
}) {
  const id = useId()
  return (
    <>
      <div className="d-cond">
        <span className="d-cond-if">if</span>
        <Text mono value={value} onChange={onChange} placeholder={placeholder || 'budget_amount > 500000'} list={id} />
      </div>
      <datalist id={id}>{fields.map((f) => <option key={f} value={(value ? value.replace(/[a-z0-9_]*$/, '') : '') + f} />)}</datalist>
    </>
  )
}

export function Card({ title, actions, children, tone }: { title: ReactNode; actions?: ReactNode; children: ReactNode; tone?: string }) {
  return (
    <div className={'d-card' + (tone ? ' ' + tone : '')}>
      <div className="d-card-head"><div className="d-card-title">{title}</div>{actions && <div className="d-card-actions">{actions}</div>}</div>
      {children}
    </div>
  )
}

export function IconBtn({ title, onClick, children, danger, disabled }: { title: string; onClick: () => void; children: ReactNode; danger?: boolean; disabled?: boolean }) {
  return <button type="button" className={'d-icon' + (danger ? ' danger' : '')} title={title} aria-label={title} onClick={onClick} disabled={disabled}>{children}</button>
}
