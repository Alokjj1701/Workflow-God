import { useMemo, useState } from 'react'
import { Icon } from '../ui'
import { Card, Num, Row, Select, Switch, Text } from './controls'
import { Draft, FIELD_TYPES, FieldDef, Model, TYPE_LABEL, edit, newFile, set, slug, usage } from './model'

type Update = (fn: (d: Draft) => Draft) => void

export default function FieldsTab({ m, draft, update }: { m: Model; draft: Draft; update: Update }) {
  const [q, setQ] = useState('')
  const [sel, setSel] = useState<string | null>(Object.keys(m.fields)[0] ?? null)
  const [creating, setCreating] = useState(false)
  const used = useMemo(() => usage(m), [m])
  const list = Object.values(m.fields).filter((f) => !q || (f.label + ' ' + f.key).toLowerCase().includes(q.toLowerCase()))
  const f = sel ? m.fields[sel] : null

  return (
    <div className="d-split">
      <div className="glass d-list-panel">
        <div className="d-list-head">
          <input className="input d-input" aria-label="Search questions" placeholder="Search questions" value={q} onChange={(e) => setQ(e.target.value)} />
          <button className="btn sm primary" onClick={() => { setCreating(true); setSel(null) }}><Icon.plus /> New</button>
        </div>
        <div className="d-list">
          {list.map((x) => (
            <button key={x.key} className={'d-list-item' + (sel === x.key && !creating ? ' on' : '') + (x.retired ? ' retired' : '')}
              onClick={() => { setSel(x.key); setCreating(false) }}>
              <span className="d-type-badge">{TYPE_LABEL[x.type]?.split(' ')[0] || x.type}</span>
              <span className="d-list-text">
                <span className="d-list-title">{x.label}{x.rules?.required && <span className="req" style={{ marginLeft: 6 }} />}</span>
                <span className="mono d-key">{x.key}{x.retired ? ' · retired' : ''}</span>
              </span>
              <span className="d-count" title="Forms it appears on">{used[x.key]?.length ?? 0}</span>
            </button>
          ))}
          {list.length === 0 && (q
            ? <div className="d-hint" style={{ padding: 16 }}>No questions match.</div>
            : <div className="d-hint" style={{ padding: 16 }}>No questions yet. A question is asked once and can appear on several steps' forms. Press <b>New</b> to add the first, or add one straight from a step in Flow.</div>)}
        </div>
      </div>
      <div className="glass d-edit-panel">
        {creating
          ? <NewField m={m} draft={draft} update={update} onCreated={(k) => { setCreating(false); setSel(k) }} onCancel={() => setCreating(false)} />
          : f ? <FieldEditor key={f.key} m={m} f={f} usedOn={used[f.key] || []} update={update} onDeleted={() => setSel(null)} />
            : <div className="d-hint" style={{ padding: 28 }}>{Object.keys(m.fields).length
              ? 'Pick a question to edit its wording, type and rules. Changes reach every form it appears on.'
              : 'Questions you add show up here. Give each one the words people will read, pick its type (text, date, money, file, table and more), and say whether it must be answered.'}</div>}
      </div>
    </div>
  )
}

function FieldEditor({ m, f, usedOn, update, onDeleted }: { m: Model; f: FieldDef; usedOn: string[]; update: Update; onDeleted: () => void }) {
  const at = (path: (string | number)[], v: unknown) => update((d) => set(d, f.file, [f.key, ...path], v))
  const rule = (k: string, v: unknown) => update((d) => edit(d, f.file, (doc) => {
    doc.setIn([f.key, 'rules', k], v)
    if (v === undefined || v === false || v === '') doc.deleteIn([f.key, 'rules', k])
    const rules = doc.getIn([f.key, 'rules']) as { items?: unknown[] } | undefined
    if (rules && rules.items?.length === 0) doc.deleteIn([f.key, 'rules'])
  }))
  const changeType = (type: string) => update((d) => edit(d, f.file, (doc) => {
    doc.setIn([f.key, 'type'], type)
    if (type === 'choice' && !f.options?.length) doc.setIn([f.key, 'options'], doc.createNode(['Option 1', 'Option 2'], { flow: true }))
    if (type !== 'choice') doc.deleteIn([f.key, 'options'])
    if (type !== 'number' && type !== 'money') { doc.deleteIn([f.key, 'rules', 'min']); doc.deleteIn([f.key, 'rules', 'max']) }
    if (type !== 'text' && type !== 'long_text') { for (const k of ['min_length', 'max_length', 'pattern']) doc.deleteIn([f.key, 'rules', k]) }
    const rules = doc.getIn([f.key, 'rules']) as { items?: unknown[] } | undefined
    if (rules && rules.items?.length === 0) doc.deleteIn([f.key, 'rules'])
  }))
  const numeric = f.type === 'number' || f.type === 'money'
  const textual = f.type === 'text' || f.type === 'long_text'

  return (
    <div className="d-pad">
      <div className="eyebrow">Question · <span className="mono" style={{ textTransform: 'none', letterSpacing: 0 }}>{f.key}</span> · {f.file}</div>
      <h2 className="h" style={{ margin: '8px 0 18px' }}>{f.label}</h2>
      <Row label="Label"><Text value={f.label} onChange={(v) => at(['label'], v || f.key)} /></Row>
      <div className="d-grid2">
        <Row label="Kind of answer"><Select value={f.type} options={FIELD_TYPES.map((t) => [t, TYPE_LABEL[t]])} onChange={changeType} /></Row>
        <Row label="Help text"><Text value={f.help} placeholder="Shown under the box" onChange={(v) => at(['help'], v)} /></Row>
      </div>
      {f.type === 'choice' && (
        <Row label="Options" hint="One per line.">
          <textarea className="input d-input" rows={Math.max(3, (f.options?.length ?? 0) + 1)} value={(f.options || []).join('\n')}
            onChange={(e) => at(['options'], e.target.value.split('\n').map((s) => s.trim()).filter(Boolean))} />
        </Row>
      )}
      <Card title="Rules">
        <Switch checked={!!f.rules?.required} label="Always required" onChange={(v) => rule('required', v || undefined)} />
        {numeric && (
          <div className="d-grid2">
            <Row label="Smallest"><Num value={f.rules?.min} onChange={(v) => rule('min', v)} /></Row>
            <Row label="Largest"><Num value={f.rules?.max} onChange={(v) => rule('max', v)} /></Row>
          </div>
        )}
        {textual && (
          <>
            <div className="d-grid2">
              <Row label="Shortest (characters)"><Num min={0} value={f.rules?.min_length} onChange={(v) => rule('min_length', v)} /></Row>
              <Row label="Longest (characters)"><Num min={1} value={f.rules?.max_length} onChange={(v) => rule('max_length', v)} /></Row>
            </div>
            <Row label="Must match pattern" hint="A regular expression, e.g. ^[A-Z]{3}-\d{4}$"><Text mono value={f.rules?.pattern} onChange={(v) => rule('pattern', v || undefined)} /></Row>
          </>
        )}
      </Card>
      <Card title="Where it's used">
        {usedOn.length ? <div className="d-chips">{usedOn.map((t) => <span key={t} className="tag">{t}</span>)}</div> : <div className="d-hint">Not on any form yet. Add it from a step's Form tab.</div>}
      </Card>
      <div className="d-danger-zone">
        <Switch checked={!!f.retired} label={<>Retired <span className="muted small">— old cases keep their answers; it can't be added to forms</span></>} onChange={(v) => at(['retired'], v || undefined)} />
        {!usedOn.length && (
          <button className="btn sm danger" style={{ marginLeft: 'auto' }} onClick={() => { update((d) => edit(d, f.file, (doc) => doc.deleteIn([f.key]))); onDeleted() }}>
            <Icon.trash /> Delete
          </button>
        )}
      </div>
    </div>
  )
}

export function NewField({ m, draft, update, onCreated, onCancel }: {
  m: Model; draft: Draft; update: Update; onCreated: (key: string) => void; onCancel: () => void
}) {
  const files = [...new Set(Object.values(m.fields).map((f) => f.file))].sort()
  const [label, setLabel] = useState('')
  const [key, setKey] = useState('')
  const [keyTouched, setKeyTouched] = useState(false)
  const [type, setType] = useState('text')
  const [file, setFile] = useState(files[0] || 'fields/custom.yaml')
  const [required, setRequired] = useState(false)
  const finalKey = keyTouched ? key : slug(label, new Set(Object.keys(m.fields)))
  const taken = !!m.fields[finalKey]
  const badKey = !/^[a-z][a-z0-9_]*$/.test(finalKey)

  const create = () => {
    const def: Record<string, unknown> = { label: label.trim(), type }
    if (type === 'choice') def.options = ['Option 1', 'Option 2']
    if (required) def.rules = { required: true }
    update((d) => (d[file] !== undefined ? set(d, file, [finalKey], def) : newFile(d, file, { [finalKey]: def })))
    onCreated(finalKey)
  }

  return (
    <div className="d-pad">
      <div className="eyebrow">New question</div>
      <h2 className="h" style={{ margin: '8px 0 18px' }}>{label || 'Untitled question'}</h2>
      <Row label="Label"><Text value={label} placeholder="e.g. Cost centre" onChange={setLabel} /></Row>
      <div className="d-grid2">
        <Row label="Key" hint={taken ? 'Already used by another question.' : badKey && finalKey ? 'Lowercase letters, digits and _ only.' : 'Used in conditions. Can’t change later.'}>
          <Text mono value={finalKey} onChange={(v) => { setKey(v); setKeyTouched(true) }} />
        </Row>
        <Row label="Kind of answer"><Select value={type} options={FIELD_TYPES.map((t) => [t, TYPE_LABEL[t]])} onChange={setType} /></Row>
      </div>
      <Row label="Saved in"><Select value={file} options={[...files, ...(files.includes('fields/custom.yaml') ? [] : ['fields/custom.yaml'])]} onChange={setFile} /></Row>
      <Switch checked={required} label="Always required" onChange={setRequired} />
      <div className="sheet-actions" style={{ marginTop: 20 }}>
        <button className="btn ghost" onClick={onCancel}>Cancel</button>
        <button className="btn primary" disabled={!label.trim() || taken || badKey || draft === undefined} onClick={create}><Icon.plus /> Create question</button>
      </div>
    </div>
  )
}
