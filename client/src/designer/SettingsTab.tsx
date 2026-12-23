import { useState } from 'react'
import { Icon } from '../ui'
import { Card, Chips, IconBtn, Row, Select, Text } from './controls'
import { Draft, Model, WorkingHoursDef, edit, set } from './model'
import YAML from 'yaml'

type Update = (fn: (d: Draft) => Draft) => void

export default function SettingsTab({ m, update }: { m: Model; update: Update }) {
  const a = m.app
  const groups = Object.keys(m.groups)
  const [newGroup, setNewGroup] = useState('')
  const groupOk = /^[A-Z][A-Za-z0-9_]*$/.test(newGroup) && !m.groups[newGroup]
  const usedBy = (g: string) => [
    ...Object.values(m.tasks).filter((t) => t.assigned_to === 'group:' + g).map((t) => t.title),
    ...(a?.who_can_start?.includes(g) ? ['starting cases'] : []),
    ...(a?.admins?.includes(g) ? ['admin'] : []),
  ]
  if (!a) return <div className="callout error"><Icon.alert />app.yaml can't be read. Fix it in Files.</div>

  return (
    <div className="d-settings">
      <div className="glass d-pad">
        <div className="eyebrow">App</div>
        <h2 className="h" style={{ margin: '8px 0 18px' }}>{a.name}</h2>
        <Row label="Name"><Text value={a.name} onChange={(v) => update((d) => set(d, 'app.yaml', ['name'], v || a.key))} /></Row>
        <Row label="Description"><Text multiline value={a.description} onChange={(v) => update((d) => set(d, 'app.yaml', ['description'], v))} /></Row>
        <Row label="Case title" hint={<>Use <span className="mono">{'{field_key}'}</span> to fill in an answer, e.g. <span className="mono">Proposal: {'{project_name}'}</span></>}>
          <Text mono value={a.case_title} placeholder={a.name + ' {project_name}'} onChange={(v) => update((d) => set(d, 'app.yaml', ['case_title'], v))} />
        </Row>
        <Row label="Workflow a case follows">
          <Select value={a.start} options={Object.values(m.workflows).map((w) => [w.key, w.title || w.key])} onChange={(v) => update((d) => set(d, 'app.yaml', ['start'], v))} />
        </Row>
        <Row label="Who can start a case" hint={a.who_can_start?.length ? undefined : 'Nobody picked: everyone can.'}>
          <Chips value={a.who_can_start || []} options={groups.map((g) => ({ key: g, label: g }))} onChange={(v) => update((d) => set(d, 'app.yaml', ['who_can_start'], v))} />
        </Row>
        <Row label="Admins" hint="Can reopen cases, fix answers and change this design.">
          <Chips value={a.admins || []} options={groups.map((g) => ({ key: g, label: g }))} onChange={(v) => update((d) => set(d, 'app.yaml', ['admins'], v))} />
        </Row>
        <WorkingHours wh={a.working_hours} update={update} />
        <div className="d-hint" style={{ marginTop: 8 }}>App key <span className="mono">{a.key}</span> is fixed: running cases are filed under it.</div>
      </div>

      <div className="glass d-pad">
        <div className="eyebrow">Teams</div>
        <h2 className="h" style={{ margin: '8px 0 18px' }}>Groups</h2>
        {groups.map((g) => {
          const uses = usedBy(g)
          return (
            <Card key={g} title={<><Icon.users /> {g}</>}
              actions={<IconBtn title={uses.length ? 'In use: ' + uses.join(', ') : 'Remove group'} danger disabled={uses.length > 0}
                onClick={() => update((d) => edit(d, 'groups.yaml', (doc) => doc.deleteIn([g])))}><Icon.trash /></IconBtn>}>
              <Text value={m.groups[g]?.description} placeholder="What this team does" onChange={(v) => update((d) => edit(d, 'groups.yaml', (doc) => {
                if (v) doc.setIn([g, 'description'], v)
                else doc.setIn([g], doc.createNode({}))
              }))} />
              {uses.length > 0 && <div className="d-hint" style={{ marginTop: 8 }}>Used for {uses.join(', ')}</div>}
            </Card>
          )
        })}
        <div className="d-inline" style={{ marginTop: 6 }}>
          <input className="input d-input" aria-label="New team name" placeholder="NewTeam" value={newGroup} onChange={(e) => setNewGroup(e.target.value.replace(/\s+/g, ''))} />
          <button className="btn sm" disabled={!groupOk} onClick={() => { update((d) => edit(d, 'groups.yaml', (doc) => doc.setIn([newGroup], doc.createNode({})))); setNewGroup('') }}>
            <Icon.plus /> Add group
          </button>
        </div>
        <div className="d-hint">Group names start with a capital letter, no spaces. People are put in groups on the People tab.</div>
      </div>
    </div>
  )
}

const DAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']
const ZONES: string[] = (() => {
  try { return (Intl as unknown as { supportedValuesOf: (k: string) => string[] }).supportedValuesOf('timeZone') } catch { return ['UTC', 'Asia/Kolkata', 'Europe/London', 'America/New_York'] }
})()
const dayText = (d: string | Date) => (d instanceof Date ? d.toISOString().slice(0, 10) : String(d))

// Working hours: when set, due times count only working time (8h is eight working hours, 2d two working days).
function WorkingHours({ wh, update }: { wh: WorkingHoursDef | undefined; update: Update }) {
  const [holidays, setHolidays] = useState((wh?.holidays || []).map(dayText).join('\n'))
  const write = (next: WorkingHoursDef | null) => update((d) => edit(d, 'app.yaml', (doc) => {
    if (!next) { if (doc.hasIn(['working_hours'])) doc.deleteIn(['working_hours']); return }
    const node = doc.createNode({}) as YAML.YAMLMap
    node.set('time_zone', next.time_zone || 'UTC')
    if (next.days?.length) { const days = doc.createNode(next.days, { flow: true }); node.set('days', days) }
    for (const k of ['from', 'to'] as const) {
      if (next[k]) { const sc = new YAML.Scalar(next[k]); sc.type = 'QUOTE_DOUBLE'; node.set(k, sc) } // quoted, or some readers take 09:30 as a number
    }
    if (next.holidays?.length) node.set('holidays', doc.createNode(next.holidays.map(dayText), { flow: true }))
    doc.setIn(['working_hours'], node)
  }))
  const on = !!wh
  const cur: WorkingHoursDef = { time_zone: wh?.time_zone, days: wh?.days, from: wh?.from, to: wh?.to, holidays: wh?.holidays?.map(dayText) }
  const bad = holidays.split(/\s+/).filter((x) => x && !/^\d{4}-\d{2}-\d{2}$/.test(x))
  return (
    <>
      <Row label="Working hours" hint={on ? 'Due times count working time only: 8h is eight working hours, 2d two working days.' : 'Off: due times count every hour of every day.'}>
        <label className="toggle compact">
          <input type="checkbox" checked={on} onChange={(e) => write(e.target.checked
            ? { time_zone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC', days: DAYS.slice(0, 5), from: '09:00', to: '17:00' } : null)} />
          <span className="track" /><span className="small">Count due times in working hours</span>
        </label>
      </Row>
      {on && (
        <>
          <Row label="Time zone">
            <Select value={cur.time_zone} options={ZONES} onChange={(v) => write({ ...cur, time_zone: v })} />
          </Row>
          <Row label="Working days">
            <Chips value={cur.days || DAYS.slice(0, 5)} options={DAYS.map((d) => ({ key: d, label: d }))}
              onChange={(v) => v.length && write({ ...cur, days: DAYS.filter((d) => v.includes(d)) })} />
          </Row>
          <Row label="Hours" hint={cur.from && cur.to && cur.from >= cur.to ? 'The day has to end after it starts.' : undefined}>
            <div className="d-inline">
              <input className="input d-input mono" type="time" aria-label="Day starts" value={cur.from || '09:00'} onChange={(e) => write({ ...cur, from: e.target.value })} />
              <span className="muted small">to</span>
              <input className="input d-input mono" type="time" aria-label="Day ends" value={cur.to || '17:00'} onChange={(e) => write({ ...cur, to: e.target.value })} />
            </div>
          </Row>
          <Row label="Holidays" hint={bad.length ? `Write dates as 2027-01-26: ${bad.slice(0, 3).join(', ')} won't count.` : 'One date per line. Nobody works on these days.'}>
            <textarea className="input d-input mono" rows={4} aria-label="Holidays, one date per line" value={holidays} placeholder={'2027-01-26\n2027-08-15'}
              onChange={(e) => setHolidays(e.target.value)}
              onBlur={() => write({ ...cur, holidays: holidays.split(/\s+/).filter((x) => /^\d{4}-\d{2}-\d{2}$/.test(x)) })} />
          </Row>
        </>
      )}
    </>
  )
}
