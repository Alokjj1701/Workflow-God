import { useMemo, useState } from 'react'
import YAML from 'yaml'
import { Avatar, Icon } from '../ui'
import { Chips, IconBtn, Text } from './controls'
import { Draft, Model, edit } from './model'

type Update = (fn: (d: Draft) => Draft) => void
type PersonRow = { id: string; name: string; groups: string[] }

export const PEOPLE_FILE = 'sample-users.yaml'

/** Reads the people file loosely for display; the server checks it strictly. */
export function readPeople(draft: Draft): PersonRow[] | null {
  const text = draft[PEOPLE_FILE]
  if (text === undefined) return []
  try {
    const raw = YAML.parse(text) || {}
    if (typeof raw !== 'object' || Array.isArray(raw)) return null
    return Object.entries(raw as Record<string, { name?: string; groups?: string[] | string }>).map(([id, v]) => ({
      id,
      name: (v && typeof v.name === 'string' && v.name) || id,
      groups: !v?.groups ? [] : Array.isArray(v.groups) ? v.groups.map(String) : [String(v.groups)],
    }))
  } catch {
    return null
  }
}

const idFor = (name: string, taken: Set<string>) => {
  const first = name.trim().toLowerCase().split(/\s+/)[0]?.replace(/[^a-z0-9]/g, '') || 'person'
  const base = /^[a-z]/.test(first) ? first : 'p' + first
  let id = base
  for (let i = 2; taken.has(id); i++) id = base + i
  return id
}

export default function PeopleTab({ m, draft, me, update }: { m: Model; draft: Draft; me: string; update: Update }) {
  const people = useMemo(() => readPeople(draft), [draft])
  const groups = Object.keys(m.groups)
  const adminGroups = m.app?.admins || []
  const [q, setQ] = useState('')
  const [name, setName] = useState('')
  const [picked, setPicked] = useState<string[]>([])

  if (people === null) return <div className="callout error"><Icon.alert /> The people file can't be read. Fix it in Files.</div>

  const isAdmin = (p: PersonRow) => p.groups.some((g) => adminGroups.includes(g))
  const admins = people.filter(isAdmin)
  const taken = new Set(people.map((p) => p.id))
  const newId = idFor(name, taken)
  const shown = people.filter((p) => !q || (p.name + ' ' + p.id + ' ' + p.groups.join(' ')).toLowerCase().includes(q.toLowerCase()))
  const groupCount = (g: string) => people.filter((p) => p.groups.includes(g)).length

  const setGroups = (id: string, gs: string[]) => update((d) => edit(d, PEOPLE_FILE, (doc) => {
    doc.setIn([id, 'groups'], doc.createNode(gs, { flow: true }))
  }))
  const rename = (id: string, v: string) => update((d) => edit(d, PEOPLE_FILE, (doc) => doc.setIn([id, 'name'], v || id)))
  const remove = (id: string) => update((d) => edit(d, PEOPLE_FILE, (doc) => doc.deleteIn([id])))
  const add = () => {
    update((d) => edit(d, PEOPLE_FILE, (doc) => {
      const node = doc.createNode({ name: name.trim(), groups: picked }, { flow: true })
      if (!doc.contents) doc.contents = doc.createNode({}) as never
      doc.setIn([newId], node)
    }))
    setName('')
    setPicked([])
  }

  return (
    <div className="d-people">
      <div className="glass d-pad">
        <div className="d-people-head">
          <div>
            <div className="eyebrow">People</div>
            <h2 className="h" style={{ margin: '8px 0 4px' }}>{people.length} {people.length === 1 ? 'person' : 'people'}</h2>
            <div className="d-hint">Changes go live when you publish, and apply to every case at once.</div>
          </div>
          {people.length > 6 && <input className="input d-input" style={{ maxWidth: 240 }} placeholder="Search people" aria-label="Search people" value={q} onChange={(e) => setQ(e.target.value)} />}
        </div>

        <div className="d-people-list">
          {shown.map((p) => {
            const you = p.id === me
            const lastAdmin = isAdmin(p) && admins.length === 1
            const lockReason = you ? 'You can’t remove yourself' : lastAdmin ? 'The only admin can’t be removed' : ''
            return (
              <div key={p.id} className="d-person">
                <Avatar name={p.name} index={people.indexOf(p)} />
                <div className="d-person-main">
                  <div className="d-person-top">
                    <Text value={p.name} onChange={(v) => rename(p.id, v)} />
                    <span className="mono d-person-id">{p.id}</span>
                    {you && <span className="d-badge">You</span>}
                    {isAdmin(p) && <span className="d-badge gold">Admin</span>}
                  </div>
                  <Chips value={p.groups} empty="In no group: sees no tasks"
                    options={groups.map((g) => ({
                      key: g,
                      label: g,
                      locked: (you || lastAdmin) && adminGroups.includes(g) && p.groups.filter((x) => adminGroups.includes(x)).length === 1
                        ? (you ? 'You can’t take away your own admin rights' : 'Someone has to stay an admin') : undefined,
                    }))}
                    onChange={(v) => setGroups(p.id, v)} />
                </div>
                <IconBtn title={lockReason || 'Remove ' + p.name} danger disabled={!!lockReason} onClick={() => remove(p.id)}><Icon.trash /></IconBtn>
              </div>
            )
          })}
          {!shown.length && <div className="d-hint">Nobody matches “{q}”.</div>}
        </div>
      </div>

      <div className="d-people-side">
        <div className="glass d-pad">
          <div className="eyebrow">Add someone</div>
          <input className="input d-input" aria-label="Full name" placeholder="Full name, e.g. Omar Khan" value={name} onChange={(e) => setName(e.target.value)} style={{ marginTop: 12 }} />
          {name.trim() && <div className="d-hint">Their id will be <span className="mono">{newId}</span>. It's how they're picked in the app and can't change later.</div>}
          <div className="d-hint" style={{ margin: '12px 0 6px' }}>Groups</div>
          <Chips value={picked} options={groups.map((g) => ({ key: g, label: g }))} onChange={setPicked} />
          <button className="btn primary" style={{ marginTop: 16, alignSelf: 'flex-start' }} disabled={!name.trim()} onClick={add}><Icon.plus /> Add person</button>
        </div>
        <div className="glass d-pad">
          <div className="eyebrow">Groups</div>
          <div className="d-group-counts">
            {groups.map((g) => (
              <div key={g} className="d-group-count">
                <span><Icon.users /> {g}{adminGroups.includes(g) && <span className="d-badge gold">Admin</span>}</span>
                <span className="mono">{groupCount(g)}</span>
              </div>
            ))}
          </div>
          <div className="d-hint" style={{ marginTop: 10 }}>Add or rename groups in App &amp; teams.</div>
        </div>
      </div>
    </div>
  )
}
