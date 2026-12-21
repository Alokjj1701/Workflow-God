import { useState } from 'react'
import { Icon } from '../ui'
import { Card, Chips, IconBtn, Row, Select, Text } from './controls'
import { Draft, Model, edit, set } from './model'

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
