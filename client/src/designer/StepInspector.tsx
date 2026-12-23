import { useState } from 'react'
import type { YAMLSeq } from 'yaml'
import { Icon } from '../ui'
import { Card, Chips, Condition, IconBtn, Num, Pills, Row, Select, Switch, Text } from './controls'
import {
  Draft, Model, Placement, TaskDef, TYPE_LABEL, WorkflowDef,
  afterList, ancestors, descendants, edit, groupOf, placementKey, put, removeFile, set,
} from './model'

type Update = (fn: (d: Draft) => Draft) => void

export default function StepInspector({ m, w, stepKey, update, onClose, onNewField, onPreview }: {
  m: Model; w: WorkflowDef; stepKey: string; update: Update; onClose: () => void; onPreview?: () => void
  onNewField: (then: (key: string) => void) => void
}) {
  const [tab, setTab] = useState<'step' | 'form' | 'buttons'>('step')
  const t = m.tasks[stepKey]
  const index = w.steps.findIndex((s) => s.task === stepKey)
  const step = w.steps[index]
  if (!step) return null
  if (step.isSubflow) return <SubflowInspector m={m} w={w} stepKey={stepKey} onClose={onClose} />

  return (
    <aside className="inspector glass" key={stepKey}>
      <div className="insp-head">
        <div style={{ minWidth: 0 }}>
          <div className="eyebrow">Step {t?.number ? String(t.number).padStart(2, '0') : ''} · <span className="mono" style={{ textTransform: 'none', letterSpacing: 0 }}>{stepKey}</span></div>
          <h2 className="h insp-title">{t?.title || stepKey}</h2>
        </div>
        {t && onPreview && <button className="btn sm ghost" onClick={onPreview} title="See this step's form as people will"><Icon.eye /> Preview</button>}
        <IconBtn title="Close" onClick={onClose}><Icon.x /></IconBtn>
      </div>
      {!t ? (
        <div className="d-pad"><div className="callout error"><Icon.alert />There is no task file for '{stepKey}'. Remove this step, or add the task in Files.</div></div>
      ) : (
        <>
          <div className="d-pad" style={{ paddingBottom: 0 }}>
            <Pills value={tab} onChange={setTab} options={[['step', 'Step'], ['form', 'Form'], ['buttons', 'Buttons']]} />
          </div>
          <div className="insp-body">
            <div className="d-hint d-tab-intro">{tab === 'step' ? 'Who does this step, and when it happens.' : tab === 'form' ? 'The questions this person answers, in sections. Show earlier answers read-only so they have what they need.' : 'What the person can do when they’re finished with the form.'}</div>
            {tab === 'step' && <StepTab m={m} w={w} t={t} index={index} update={update} onDeleted={onClose} />}
            {tab === 'form' && <FormTab m={m} t={t} update={update} onNewField={onNewField} />}
            {tab === 'buttons' && <ButtonsTab m={m} w={w} t={t} update={update} />}
          </div>
        </>
      )}
    </aside>
  )
}

// A step that starts sub-cases. Shown read-only here; its steps are edited by picking that workflow.
function SubflowInspector({ m, w, stepKey, onClose }: { m: Model; w: WorkflowDef; stepKey: string; onClose: () => void }) {
  const step = w.steps.find((s) => s.task === stepKey)!
  const sw = m.workflows[stepKey]
  const list = sw?.steps.map((s) => (s.isSubflow ? m.workflows[s.task]?.title || s.task : m.tasks[s.task]?.title || s.task)) || []
  return (
    <aside className="inspector glass" key={stepKey}>
      <div className="insp-head">
        <div style={{ minWidth: 0 }}>
          <div className="eyebrow">Sub-cases · <span className="mono" style={{ textTransform: 'none', letterSpacing: 0 }}>{stepKey}</span></div>
          <h2 className="h insp-title">{sw?.title || stepKey}</h2>
        </div>
        <IconBtn title="Close" onClick={onClose}><Icon.x /></IconBtn>
      </div>
      <div className="insp-body d-pad">
        {!sw && <div className="callout error"><Icon.alert />There is no workflow called '{stepKey}'. Add it in Files.</div>}
        <p className="muted small">
          {step.for_each
            ? <>Starts one sub-case for each row of <b className="mono">{step.for_each}</b>. The main case waits until every sub-case finishes.</>
            : <>Starts one sub-case. The main case waits until it finishes.</>}
          {step.on_child_reject === 'reject_case' && <> If a sub-case is rejected, the whole case is rejected.</>}
        </p>
        {step.when && <p className="small"><Icon.branch /> Runs only if <span className="mono">{step.when}</span></p>}
        {afterList(step).length > 0 && <p className="small">Waits for {afterList(step).map((a) => m.tasks[a]?.title || m.workflows[a]?.title || a).join(', ')}</p>}
        {list.length > 0 && (
          <>
            <div className="eyebrow" style={{ margin: '14px 0 8px' }}>Steps inside</div>
            <ol className="small sub-steps">{list.map((x, i) => <li key={i}>{x}</li>)}</ol>
          </>
        )}
        <p className="muted small">To change the steps inside, pick <b>{sw?.title || stepKey}</b> in the workflow list above. To change how sub-cases start, edit the workflow file in Files.</p>
      </div>
    </aside>
  )
}

// ── Step ─────────────────────────────────────────────────────────────────────

function StepTab({ m, w, t, index, update, onDeleted }: { m: Model; w: WorkflowDef; t: TaskDef; index: number; update: Update; onDeleted: () => void }) {
  const step = w.steps[index]
  const [confirm, setConfirm] = useState(false)
  const blocked = descendants(w, step.task)
  const after = afterList(step)
  const fieldKeys = Object.keys(m.fields)

  const remove = () => update((d) => {
    // Steps that waited for this one now wait for what it waited for, so the flow stays joined up.
    let next = edit(d, w.file, (doc) => {
      w.steps.forEach((s, i) => {
        if (i === index || !afterList(s).includes(step.task)) return
        const joined = [...new Set(afterList(s).flatMap((a) => (a === step.task ? after : [a])))]
        put(doc, ['steps', i, 'after'], joined.length === 1 ? joined[0] : joined)
      })
      doc.deleteIn(['steps', index])
    })
    for (const other of Object.values(m.tasks)) {
      const to = other.buttons?.return?.to
      if (other.key === t.key || !to?.includes(step.task)) continue
      const left = to.filter((x) => x !== step.task)
      next = set(next, other.file, left.length ? ['buttons', 'return', 'to'] : ['buttons', 'return'], left.length ? left : undefined)
    }
    const stillUsed = Object.values(m.workflows).some((o) => o.key !== w.key && o.steps.some((s) => s.task === t.key))
    return stillUsed ? next : removeFile(next, t.file)
  })

  return (
    <>
      <Row label="Title" hint="What people see in their task list and at the top of the form."><Text value={t.title} onChange={(v) => update((d) => set(d, t.file, ['title'], v || t.key))} /></Row>
      <Row label="What the person should do" hint="A sentence or two of instructions, in the words you'd use with a new colleague."><Text multiline value={t.description} placeholder="Shown at the top of the form" onChange={(v) => update((d) => set(d, t.file, ['description'], v))} /></Row>
      <div className="d-grid2">
        <Row label="Done by" hint="Everyone in this team sees the task in their queue, and one of them takes it.">
          <Select value={groupOf(t.assigned_to)} options={Object.keys(m.groups)} onChange={(v) => update((d) => set(d, t.file, ['assigned_to'], 'group:' + v))} />
        </Row>
        <Row label="Task number" hint="Optional. Shown as “Task 3” so people can talk about steps."><Num min={1} value={t.number} onChange={(v) => update((d) => set(d, t.file, ['number'], v))} /></Row>
      </div>
      <Row label="Starts after" hint={after.length ? (after.length > 1 ? 'Opens once all of these are done or skipped.' : undefined) : 'Opens as soon as a case starts.'}>
        <Chips value={after}
          options={w.steps.filter((s) => s.task !== step.task).map((s) => ({
            key: s.task, label: m.tasks[s.task]?.title || s.task,
            disabled: blocked.has(s.task) ? 'That step already comes after this one' : undefined,
          }))}
          onChange={(v) => update((d) => set(d, w.file, ['steps', index, 'after'], v.length === 1 ? v[0] : v))} />
      </Row>
      <Row label="Only runs" hint={step.when ? 'Skipped when this is false; steps after it still go ahead.' : 'Always runs. Add a condition to skip it sometimes.'}>
        <Condition value={step.when} fields={fieldKeys} onChange={(v) => update((d) => set(d, w.file, ['steps', index, 'when'], v))} />
      </Row>
      <Row label="Attachments" hint={t.attachments?.allowed ? 'Files are kept with the case. Uploads are checked for type and size.' : 'Off: this step has no place for extra files. A question can still ask for a file.'}>
        <div className="d-inline">
          <Switch checked={!!t.attachments?.allowed} label="People can attach files"
            onChange={(v) => update((d) => set(d, t.file, ['attachments'], v ? { allowed: true, max_files: t.attachments?.max_files ?? 5 } : undefined))} />
          {t.attachments?.allowed && <div style={{ width: 110 }}><Num min={1} value={t.attachments.max_files} placeholder="Max" onChange={(v) => update((d) => set(d, t.file, ['attachments', 'max_files'], v))} /></div>}
        </div>
      </Row>
      <div className="d-danger-zone">
        {confirm ? (
          <>
            <span className="small">Remove “{t.title}” and its task file?</span>
            <button className="btn sm ghost" onClick={() => setConfirm(false)}>Keep it</button>
            <button className="btn sm danger solid" onClick={() => { remove(); onDeleted() }}><Icon.trash /> Remove</button>
          </>
        ) : <button className="btn sm danger" onClick={() => setConfirm(true)}><Icon.trash /> Remove step</button>}
      </div>
    </>
  )
}

// ── Form ─────────────────────────────────────────────────────────────────────

function FormTab({ m, t, update, onNewField }: { m: Model; t: TaskDef; update: Update; onNewField: (then: (k: string) => void) => void }) {
  const groups = Object.keys(m.groups)
  const fieldKeys = Object.keys(m.fields)
  const onForm = new Set(t.form.flatMap((s) => [...(s.include ? (m.questionSets[s.include]?.fields || []) : []), ...(s.fields || [])].map(placementKey)))
  const sec = (i: number, key: string, v: unknown) => update((d) => set(d, t.file, ['form', i, key], v))

  const [whenOpen, setWhenOpen] = useState<Set<number>>(new Set())
  const moveSection = (i: number, by: number) => {
    update((d) => edit(d, t.file, (doc) => {
      const seq = doc.getIn(['form']) as YAMLSeq
      const [x] = seq.items.splice(i, 1)
      seq.items.splice(i + by, 0, x)
    }))
    setWhenOpen(new Set())
  }
  const setFields = (i: number, fields: (string | Placement)[]) => sec(i, 'fields', fields.length ? fields : (t.form[i].include ? undefined : []))
  const addTo = (i: number, key: string) => setFields(i, [...(t.form[i].fields || []), key])

  return (
    <>
      {t.form.map((s, i) => (
        <Card key={i}
          title={<input className="d-ghost-input" value={s.section} onChange={(e) => sec(i, 'section', e.target.value || 'Section')} aria-label="Section title" />}
          actions={<>
            <IconBtn title="Move up" disabled={i === 0} onClick={() => moveSection(i, -1)}><Icon.up /></IconBtn>
            <IconBtn title="Move down" disabled={i === t.form.length - 1} onClick={() => moveSection(i, 1)}><Icon.down /></IconBtn>
            <IconBtn title="Remove section" danger onClick={() => { update((d) => edit(d, t.file, (doc) => doc.deleteIn(['form', i]))); setWhenOpen(new Set()) }}><Icon.trash /></IconBtn>
          </>}>
          <div className="d-grid2">
            <Row label="Question set" hint="A ready-made group of questions you can reuse on several steps.">
              <Select value={s.include} placeholder="None" options={Object.values(m.questionSets).map((q) => [q.key, q.label || q.key])}
                onChange={(v) => update((d) => edit(d, t.file, (doc) => {
                  put(doc, ['form', i, 'include'], v)
                  if (!v && !s.fields) put(doc, ['form', i, 'fields'], [])
                }))} />
            </Row>
            <Row label="Who sees it">
              <Select value={s.visible_to?.length ? 'some' : ''} placeholder="Everyone on the case" options={[['some', 'Only some groups']]}
                onChange={(v) => sec(i, 'visible_to', v ? groups.slice(0, 1) : undefined)} />
            </Row>
          </div>
          {!!s.visible_to?.length && <Row label="Groups that see this section"><Chips value={s.visible_to} options={groups.map((g) => ({ key: g, label: g }))} onChange={(v) => sec(i, 'visible_to', v.length ? v : undefined)} /></Row>}
          <Switch checked={!!s.read_only} label="Read only (shown for reference)" onChange={(v) => sec(i, 'read_only', v || undefined)} />
          {(s.visible_when !== undefined || whenOpen.has(i))
            ? <Row label="Section shows"><Condition value={s.visible_when} fields={fieldKeys} onChange={(v) => sec(i, 'visible_when', v || undefined)} /></Row>
            : <button className="d-link" onClick={() => setWhenOpen(new Set(whenOpen).add(i))}>+ Show this section only sometimes</button>}

          {s.include && (
            <div className="d-included">
              <Icon.layers /> Includes {m.questionSets[s.include]?.fields.length ?? 0} questions from “{m.questionSets[s.include]?.label || s.include}”
            </div>
          )}
          <div className="d-fields">
            {(s.fields || []).map((p, fi) => (
              <FieldRow key={placementKey(p) + fi} m={m} p={p} sectionReadOnly={!!s.read_only} groups={groups}
                first={fi === 0} last={fi === (s.fields || []).length - 1}
                onChange={(np) => setFields(i, (s.fields || []).map((x, j) => (j === fi ? np : x)))}
                onMove={(by) => { const f = [...(s.fields || [])]; const [x] = f.splice(fi, 1); f.splice(fi + by, 0, x); setFields(i, f) }}
                onRemove={() => setFields(i, (s.fields || []).filter((_, j) => j !== fi))} />
            ))}
          </div>
          <div className="d-add-field">
            <select className="input d-input" value="" onChange={(e) => {
              if (e.target.value === '__new') onNewField((k) => addTo(i, k))
              else if (e.target.value) addTo(i, e.target.value)
            }}>
              <option value="">+ Add a question…</option>
              {Object.values(m.fields).filter((f) => !f.retired && !onForm.has(f.key)).map((f) => <option key={f.key} value={f.key}>{f.label} · {TYPE_LABEL[f.type] || f.type}</option>)}
              <option value="__new">✦ New question…</option>
            </select>
          </div>
        </Card>
      ))}
      {t.form.length === 0 && <div className="d-hint d-empty-help">No questions on this step yet. Add a section, give it a heading people will understand (like “Your request”), then add questions to it. A question you've already made can be reused here.</div>}
      <button className="btn sm" onClick={() => update((d) => edit(d, t.file, (doc) => {
        if (!doc.hasIn(['form'])) put(doc, ['form'], [])
        doc.addIn(['form'], doc.createNode({ section: 'New section', fields: [] }))
      }))}><Icon.plus /> Add section</button>
    </>
  )
}

function FieldRow({ m, p, sectionReadOnly, groups, first, last, onChange, onMove, onRemove }: {
  m: Model; p: string | Placement; sectionReadOnly: boolean; groups: string[]; first: boolean; last: boolean
  onChange: (p: string | Placement) => void; onMove: (by: number) => void; onRemove: () => void
}) {
  const pl: Placement = typeof p === 'string' ? { field: p } : p
  const f = m.fields[pl.field]
  const [open, setOpen] = useState(!!(pl.required_when || pl.visible_when || pl.visible_to))
  const patch = (x: Partial<Placement>) => {
    const next: Placement = { ...pl, ...x }
    for (const k of Object.keys(next) as (keyof Placement)[]) if (next[k] === undefined || next[k] === '' || (Array.isArray(next[k]) && !(next[k] as unknown[]).length)) delete next[k]
    onChange(Object.keys(next).length === 1 ? next.field : next)
  }
  const req = pl.required === true ? 'yes' : pl.required === false ? 'no' : 'def'
  const baseRequired = !!f?.rules?.required

  return (
    <div className={'d-field' + (f ? '' : ' missing')}>
      <div className="d-field-main">
        <div className="d-field-name">
          <span>{f?.label || pl.field}</span>
          <span className="mono d-key">{pl.field}{f ? ' · ' + (TYPE_LABEL[f.type] || f.type) : ' · missing'}</span>
        </div>
        <div className="d-field-actions">
          {!sectionReadOnly && !pl.read_only && (
            <select className="d-mini" value={req} onChange={(e) => patch({ required: e.target.value === 'def' ? undefined : e.target.value === 'yes' })} title="Required on this form?">
              <option value="def">{baseRequired ? 'Required (default)' : 'Optional (default)'}</option>
              <option value="yes">Required here</option>
              <option value="no">Optional here</option>
            </select>
          )}
          <IconBtn title="More options" onClick={() => setOpen(!open)}><Icon.gear /></IconBtn>
          <IconBtn title="Move up" disabled={first} onClick={() => onMove(-1)}><Icon.up /></IconBtn>
          <IconBtn title="Move down" disabled={last} onClick={() => onMove(1)}><Icon.down /></IconBtn>
          <IconBtn title="Remove from form" danger onClick={onRemove}><Icon.x /></IconBtn>
        </div>
      </div>
      {open && (
        <div className="d-field-more">
          {!sectionReadOnly && <Switch checked={!!pl.read_only} label="Read only here" onChange={(v) => patch({ read_only: v || undefined })} />}
          {!sectionReadOnly && !pl.read_only && <Row label="Required when"><Condition value={pl.required_when} fields={Object.keys(m.fields)} onChange={(v) => patch({ required_when: v })} placeholder="budget_amount > 1000000" /></Row>}
          <Row label="Shown when"><Condition value={pl.visible_when} fields={Object.keys(m.fields)} onChange={(v) => patch({ visible_when: v })} placeholder="department = &quot;Finance&quot;" /></Row>
          <Row label="Only these groups see it" hint={pl.visible_to?.length ? undefined : 'Everyone who sees the section sees this question.'}>
            <Chips value={pl.visible_to || []} options={groups.map((g) => ({ key: g, label: g }))} onChange={(v) => patch({ visible_to: v })} />
          </Row>
        </div>
      )}
    </div>
  )
}

// ── Buttons ──────────────────────────────────────────────────────────────────

function ButtonsTab({ m, w, t, update }: { m: Model; w: WorkflowDef; t: TaskDef; update: Update }) {
  const earlier = ancestors(w, t.key)
  const b = t.buttons || {}
  const setB = (path: string[], v: unknown) => update((d) => set(d, t.file, ['buttons', ...path], v))
  return (
    <>
      <Card title={<><span className="d-dot ok" /> Submit</>}>
        <Row label="Button label" hint="Passes the case on to the next step. Name it after what it does, like “Send for approval”."><Text value={b.submit?.label} placeholder="Submit" onChange={(v) => setB(['submit'], v ? { label: v } : undefined)} /></Row>
      </Card>

      <Card tone={b.return ? 'warn' : undefined} title={<><span className="d-dot warn" /> Send back</>}
        actions={<Switch checked={!!b.return} label="" onChange={(v) => setB(['return'], v ? { label: 'Send back', to: earlier.slice(-1), comment: 'required' } : undefined)} />}>
        {!earlier.length && !b.return && <div className="d-hint">Only a step that comes after another one can send a case back.</div>}
        {!b.return && earlier.length > 0 && <div className="d-hint">Off: this step can't send the case back.</div>}
        {b.return && (
          <>
            <Row label="Button label"><Text value={b.return.label} placeholder="Send back" onChange={(v) => setB(['return', 'label'], v)} /></Row>
            <Row label="Can send back to">
              <Chips value={b.return.to} empty="No earlier steps." options={earlier.map((k) => ({ key: k, label: m.tasks[k]?.title || k }))}
                onChange={(v) => setB(['return', 'to'], v)} />
            </Row>
            <Row label="Comment" hint="Asking for a comment tells the earlier step what to fix."><Pills value={b.return.comment || 'optional'} onChange={(v) => setB(['return', 'comment'], v)} options={[['required', 'Required'], ['optional', 'Optional']]} /></Row>
          </>
        )}
      </Card>

      <Card tone={b.reject ? 'bad' : undefined} title={<><span className="d-dot bad" /> Reject</>}
        actions={<Switch checked={!!b.reject} label="" onChange={(v) => setB(['reject'], v ? { label: 'Reject', reason: 'required' } : undefined)} />}>
        {!b.reject && <div className="d-hint">Off: this step can't end the case.</div>}
        {b.reject && (
          <>
            <Row label="Button label"><Text value={b.reject.label} placeholder="Reject" onChange={(v) => setB(['reject', 'label'], v)} /></Row>
            <Row label="Reason" hint="Rejecting ends the case. The reason is kept on its history."><Pills value={b.reject.reason || 'optional'} onChange={(v) => setB(['reject', 'reason'], v)} options={[['required', 'Required'], ['optional', 'Optional']]} /></Row>
          </>
        )}
      </Card>
    </>
  )
}

