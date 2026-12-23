import { useEffect, useState } from 'react'
import { api, Away, AdminPerson, GroupInfo, ImportResult, Me } from '../api'
import { Avatar, Callout, Empty, Icon, Skeleton, ago, fullDate, haptic, whileLive } from '../ui'
import { askFirst, tell } from '../confirm'

const PAGE = 50

// Admin screen for people: find, add, edit, switch off, reset passwords and load a CSV.
// Admins look after people and designs; everybody else just works on tasks.
export default function Users({ me, editId }: { me: Me; editId?: string }) {
  const [people, setPeople] = useState<AdminPerson[] | null>(null)
  const [total, setTotal] = useState(0)
  const [groups, setGroups] = useState<GroupInfo[]>([])
  const [q, setQ] = useState('')
  const [group, setGroup] = useState('')
  const [role, setRole] = useState('')
  const [show, setShow] = useState<'active' | 'off' | 'all'>('active')
  const [testOnly, setTestOnly] = useState(false)
  const [offset, setOffset] = useState(0)
  const [error, setError] = useState('')
  const [editing, setEditing] = useState<AdminPerson | 'new' | null>(null)
  const [awayFor, setAwayFor] = useState<AdminPerson | null>(null)
  const [importing, setImporting] = useState(false)
  const [secret, setSecret] = useState<{ who: string; password: string } | null>(null)
  const [bump, setBump] = useState(0)

  useEffect(() => { api.groups().then(setGroups).catch(() => {}) }, [bump])
  // Opened from a link like #/admin/users/edit/<id>: open that person's form.
  useEffect(() => {
    if (!editId) return
    api.users({ q: editId, limit: 20 }).then((r) => { const p = r.people.find((x) => x.id === editId); if (p) setEditing(p) }).catch(() => {})
  }, [editId])
  useEffect(() => {
    const live = { current: true }
    const t = window.setTimeout(() => {
      api.users({
        q: q.trim() || undefined, group: group || undefined, role: role || undefined,
        active: show === 'all' ? undefined : show === 'active', test: testOnly ? true : undefined, offset, limit: PAGE,
      }).then(whileLive(live, (r) => { setPeople(r.people); setTotal(r.total); setError('') })).catch(whileLive(live, (e) => setError(e.message)))
    }, 200)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [q, group, role, show, testOnly, offset, bump])

  const reload = () => setBump((b) => b + 1)
  const filter = <T,>(set: (v: T) => void) => (v: T) => { set(v); setOffset(0) }

  const toggleActive = async (p: AdminPerson) => {
    if (p.active && !(await askFirst({
      title: `Switch off ${p.name}?`,
      body: 'They are signed out at once and can no longer sign in. Team tasks they had taken go back to their team\'s queue. You can switch them on again later.',
      action: 'Switch off', danger: true,
    }))) return
    try {
      const r = await api.setUserActive(p.id, !p.active)
      haptic('success')
      reload()
      if (!p.active) return
      const parts = []
      if (r.backInQueue) parts.push(`${r.backInQueue} team ${r.backInQueue === 1 ? 'task went' : 'tasks went'} back to the queue.`)
      if (r.stillWithThem) parts.push(`${r.stillWithThem} ${r.stillWithThem === 1 ? 'task was' : 'tasks were'} given to ${p.name} by name. Hand ${r.stillWithThem === 1 ? 'it' : 'them'} to someone on Open work.`)
      if (parts.length) tell(`${p.name} is switched off`, parts.join(' '))
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    }
  }
  const reset = async (p: AdminPerson) => {
    if (!(await askFirst({ title: `Give ${p.name} a new temporary password?`, body: 'Their old one stops working at once and they are signed out everywhere.', action: 'Reset password' }))) return
    try {
      const r = await api.resetPassword(p.id)
      setSecret({ who: p.name, password: r.temporaryPassword })
      reload()
    } catch (e) {
      setError((e as Error).message)
    }
  }
  const removeTest = async () => {
    if (!(await askFirst({ title: 'Remove every test person?', body: 'Everyone marked as test data is removed. Real people are not touched.', action: 'Remove test people', danger: true }))) return
    try {
      const r = await api.deleteTestUsers()
      setSecret(null)
      setError('')
      tell(`Removed ${r.deleted} test ${r.deleted === 1 ? 'person' : 'people'}`)
      reload()
    } catch (e) {
      setError((e as Error).message)
    }
  }

  return (
    <div className="enter">
      <section className="hero">
        <div className="eyebrow">Admin</div>
        <h1 className="display">People</h1>
        <p className="lede">Add the people who work on tasks, put them in teams, and switch off anyone who leaves. Teams decide which tasks someone sees.</p>
        <div className="hero-meta">
          <span><b className="mono">{total}</b> {show === 'off' ? 'switched off' : show === 'active' ? 'active' : 'in total'}</span>
          <span><b className="mono">{groups.length}</b> teams</span>
        </div>
      </section>

      <div className="toolbar">
        <button className="btn primary" onClick={() => { setEditing('new'); setImporting(false) }}><Icon.plus /> Add a person</button>
        <button className="btn" onClick={() => { setImporting(!importing); setEditing(null) }}><Icon.upload /> Load a CSV file</button>
        <span className="spacer" />
        <button className="btn ghost danger" onClick={removeTest}><Icon.trash /> Remove test people</button>
      </div>

      {secret && (
        <div className="sheet glass">
          <div className="sheet-head">
            <span className="sheet-icon"><Icon.lock /></span>
            <div><h3 className="h" style={{ fontSize: 20 }}>Temporary password for {secret.who}</h3><div className="muted small">Shown once. Pass it on privately; they choose their own when they first sign in.</div></div>
          </div>
          <div className="secret mono">{secret.password}
            <button className="d-icon" title="Copy" aria-label="Copy the password" onClick={() => { navigator.clipboard?.writeText(secret.password); haptic('success') }}><Icon.copy /></button>
          </div>
          <div className="sheet-actions"><button className="btn" onClick={() => setSecret(null)}>Done</button></div>
        </div>
      )}

      {editing && <PersonForm person={editing === 'new' ? null : editing} groups={groups} me={me}
        onClose={() => setEditing(null)}
        onSaved={(temp, who) => { setEditing(null); if (temp) setSecret({ who, password: temp }); reload() }} />}
      {importing && <ImportPanel onClose={() => setImporting(false)} onDone={reload} />}
      {awayFor && <AwayPanel person={awayFor} onClose={() => setAwayFor(null)} />}

      <section className="card glass">
        <div className="case-filters">
          <input className="input sm" type="search" maxLength={200} placeholder="Search by name, login or email" value={q} onChange={(e) => filter(setQ)(e.target.value)} aria-label="Search people" />
          <select className="input sm" value={group} onChange={(e) => filter(setGroup)(e.target.value)} aria-label="Team">
            <option value="">All teams</option>
            {groups.map((g) => <option key={g.name} value={g.name}>{g.name} ({g.members})</option>)}
          </select>
          <select className="input sm" value={role} onChange={(e) => filter(setRole)(e.target.value)} aria-label="Role">
            <option value="">Admins and workers</option>
            <option value="admin">Admins</option>
            <option value="worker">Workers</option>
          </select>
          <select className="input sm" value={show} onChange={(e) => filter(setShow)(e.target.value as 'active')} aria-label="Status">
            <option value="active">Active</option>
            <option value="off">Switched off</option>
            <option value="all">Everyone</option>
          </select>
          <label className="toggle compact">
            <input type="checkbox" checked={testOnly} onChange={(e) => filter(setTestOnly)(e.target.checked)} />
            <span className="track" /><span>Test people only</span>
          </label>
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        {!people ? <Skeleton rows={6} /> : people.length === 0 ? (q || group || role || testOnly || show !== 'active'
          ? <Empty title="Nobody matches">Try another search or filter.</Empty>
          : <Empty title="No people yet">Add people one by one with Add a person, or load everyone at once from a CSV file. Each gets a temporary password to change when they first sign in.</Empty>) : (
          <div className="rows">
            {people.map((p, i) => (
              <div key={p.id} className={'row-item person-row' + (p.active ? '' : ' off')}>
                <Avatar name={p.name} index={offset + i} />
                <span className="row-main">
                  <div className="row-title">
                    {p.name}
                    {p.role === 'admin' && <span className="tag">Admin</span>}
                    {p.test && <span className="tag test-tag">Test</span>}
                    {!p.active && <span className="tag warn-tag">Switched off</span>}
                    {p.locked && <span className="tag warn-tag">Locked for a while</span>}
                  </div>
                  <div className="row-sub">
                    <span className="mono">{p.id}</span>{p.email && <> · {p.email}</>}
                    {' · '}{p.lastLoginAt ? <span title={fullDate(p.lastLoginAt)}>signed in {ago(p.lastLoginAt)}</span> : 'never signed in'}
                  </div>
                  {p.groups.length > 0 && <div className="row-groups">{p.groups.slice(0, 6).map((g) => <span key={g} className="tag">{g}</span>)}{p.groups.length > 6 && <span className="muted small">+{p.groups.length - 6} more</span>}</div>}
                </span>
                <span className="row-actions">
                  <button className="btn sm" onClick={() => { setEditing(p); setImporting(false) }}><Icon.pen /> Edit</button>
                  <button className="btn ghost sm" onClick={() => reset(p)} disabled={!p.active}><Icon.lock /> New password</button>
                  <button className="btn ghost sm" onClick={() => { setAwayFor(p); setEditing(null); setImporting(false) }} disabled={!p.active}
                    aria-label={`Out of office for ${p.name}`}><Icon.clock /> Away</button>
                  {p.id !== me.id && <button className={'btn ghost sm' + (p.active ? ' danger' : '')} onClick={() => toggleActive(p)}>{p.active ? 'Switch off' : 'Switch on'}</button>}
                </span>
              </div>
            ))}
          </div>
        )}
        {people && total > PAGE && (
          <div className="more-row">
            <button className="btn ghost sm" disabled={offset === 0} onClick={() => setOffset(Math.max(0, offset - PAGE))}><Icon.back /> Previous</button>
            <span className="muted small mono">{offset + 1}–{Math.min(offset + PAGE, total)} of {total}</span>
            <button className="btn ghost sm" disabled={offset + PAGE >= total} onClick={() => setOffset(offset + PAGE)}>Next <Icon.arrow /></button>
          </div>
        )}
      </section>
    </div>
  )
}

function PersonForm({ person, groups, me, onClose, onSaved }: {
  person: AdminPerson | null; groups: GroupInfo[]; me: Me; onClose: () => void; onSaved: (tempPassword: string | null, who: string) => void
}) {
  const [id, setId] = useState(person?.id || '')
  const [name, setName] = useState(person?.name || '')
  const [email, setEmail] = useState(person?.email || '')
  const [role, setRole] = useState<string>(person?.role || 'worker')
  const [picked, setPicked] = useState<string[]>(person?.groups || [])
  const [newGroup, setNewGroup] = useState('')
  const [find, setFind] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const all = Array.from(new Set([...groups.map((g) => g.name), ...picked])).sort()
  const shown = all.filter((g) => !find || g.toLowerCase().includes(find.toLowerCase()))
  const flip = (g: string) => setPicked(picked.includes(g) ? picked.filter((x) => x !== g) : [...picked, g])

  const save = async () => {
    setBusy(true)
    setError('')
    try {
      if (person) {
        await api.updateUser(person.id, { name, email, role, groups: picked })
        haptic('success')
        onSaved(null, name)
      } else {
        const r = await api.createUser({ id: id.trim(), name: name.trim(), email: email.trim() || undefined, role, groups: picked })
        haptic('success')
        onSaved(r.temporaryPassword, r.person.name)
      }
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="sheet glass">
      <div className="sheet-head">
        <span className="sheet-icon"><Icon.user /></span>
        <div><h3 className="h" style={{ fontSize: 22 }}>{person ? `Edit ${person.name}` : 'Add a person'}</h3>
          <div className="muted small">{person ? 'Changes to teams apply to the tasks they see straight away.' : 'They get a temporary password and choose their own when they first sign in.'}</div></div>
      </div>
      <div className="fields two">
        <div className="field"><label htmlFor="p-id">Login</label>
          <input id="p-id" className="input" value={id} disabled={!!person} placeholder="e.g. priya.shah" onChange={(e) => setId(e.target.value)} /></div>
        <div className="field"><label htmlFor="p-name">Full name</label>
          <input id="p-name" className="input" value={name} onChange={(e) => setName(e.target.value)} /></div>
        <div className="field"><label htmlFor="p-email">Email <span className="muted small">(for notifications)</span></label>
          <input id="p-email" className="input" type="email" value={email} onChange={(e) => setEmail(e.target.value)} /></div>
        <div className="field"><label>Role</label>
          <div className="segmented" data-v={role === 'admin' ? 'false' : 'true'} role="group">
            <span className="thumb" />
            <button type="button" aria-pressed={role === 'worker'} onClick={() => setRole('worker')}>Worker</button>
            <button type="button" aria-pressed={role === 'admin'} disabled={person?.id === me.id} onClick={() => setRole('admin')}>Admin</button>
          </div>
          <div className="help">{role === 'admin' ? 'Admins add people, change designs and reopen cases. They do not work on tasks.' : 'Workers work on the tasks for their teams.'}</div>
        </div>
      </div>
      <div className="field">
        <label>Teams <span className="muted small mono">{picked.length} picked</span></label>
        <input className="input sm" type="search" maxLength={200} placeholder="Find a team" aria-label="Find a team" value={find} onChange={(e) => setFind(e.target.value)} />
        <div className="team-pick">
          {shown.map((g) => (
            <button key={g} type="button" className={'multi-opt' + (picked.includes(g) ? ' on' : '')} aria-pressed={picked.includes(g)} onClick={() => flip(g)}>
              <span className="multi-box">{picked.includes(g) && <Icon.check />}</span>{g}
            </button>
          ))}
        </div>
        <div className="inline-add">
          <input className="input sm" placeholder="New team name" aria-label="New team name" value={newGroup} onChange={(e) => setNewGroup(e.target.value.replace(/[^A-Za-z0-9_]/g, '_'))} />
          <button type="button" className="btn sm" disabled={!newGroup} onClick={() => { if (!picked.includes(newGroup)) setPicked([...picked, newGroup]); setNewGroup('') }}><Icon.plus /> Add team</button>
        </div>
        {person && person.groups.some((g) => !picked.includes(g)) && (
          <div className="help">Taking {person.name.split(' ')[0]} out of a team puts the tasks they had taken from it back in its queue.</div>
        )}
      </div>
      {error && <Callout kind="error">{error}</Callout>}
      <div className="sheet-actions">
        <button className="btn ghost" onClick={onClose}>Cancel</button>
        <button className="btn primary" disabled={busy || !name.trim() || (!person && !id.trim())} onClick={save}>{busy ? <Icon.spinner /> : <Icon.check />} {person ? 'Save changes' : 'Add person'}</button>
      </div>
    </section>
  )
}

function ImportPanel({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const [file, setFile] = useState<File | null>(null)
  const [password, setPassword] = useState('')
  const [test, setTest] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState<ImportResult | null>(null)
  const run = async () => {
    if (!file) return
    setBusy(true)
    setError('')
    setResult(null)
    try {
      const r = await api.importUsers(file, password, test)
      setResult(r)
      haptic(r.problems.length ? 'warn' : 'success')
      if (!r.problems.length) onDone()
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <section className="sheet glass">
      <div className="sheet-head">
        <span className="sheet-icon"><Icon.upload /></span>
        <div><h3 className="h" style={{ fontSize: 22 }}>Load people from a CSV file</h3>
          <div className="muted small">Columns: <span className="mono">id, name, email, role, groups</span>. Separate teams with <span className="mono">;</span>. If any row has a problem, nothing is loaded.</div></div>
      </div>
      <label className="dropzone">
        <span className="icon-well"><Icon.upload /></span>
        <span><div>{file ? file.name : <>Choose a <u>.csv file</u></>}</div><div className="muted small">People already there are updated, not duplicated.</div></span>
        <input type="file" accept=".csv,text/csv" onChange={(e) => setFile(e.target.files?.[0] || null)} />
      </label>
      <div className="fields two">
        <div className="field"><label htmlFor="imp-pw">Starting password for new people <span className="muted small">(optional)</span></label>
          <input id="imp-pw" className="input" type="text" autoComplete="off" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="Leave empty to make one for each person" />
          <div className="help">Everyone chooses their own password when they first sign in.</div></div>
        <div className="field"><label>&nbsp;</label>
          <label className="toggle"><input type="checkbox" checked={test} onChange={(e) => setTest(e.target.checked)} /><span className="track" /><span>Mark them as test people <span className="muted">(easy to remove later)</span></span></label></div>
      </div>
      {error && <Callout kind="error">{error}</Callout>}
      {result && (
        result.problems.length ? (
          <Callout kind="error">
            Nothing was loaded. Fix these rows and try again:
            <ul className="problems">{result.problems.slice(0, 12).map((p, i) => <li key={i}>{p}</li>)}</ul>
            {result.problems.length > 12 && <div>and {result.problems.length - 12} more.</div>}
          </Callout>
        ) : (
          <Callout kind="info">
            Added {result.created}, updated {result.updated}, unchanged {result.unchanged}.
            {result.temporaryPasswords.length > 0 && (
              <details style={{ marginTop: 8 }}>
                <summary>Temporary passwords for {result.temporaryPasswords.length} new {result.temporaryPasswords.length === 1 ? 'person' : 'people'} (shown once)</summary>
                <div className="secret-list mono">{result.temporaryPasswords.map((t) => <div key={t.person.id}>{t.person.id}, {t.temporaryPassword}</div>)}</div>
              </details>
            )}
          </Callout>
        )
      )}
      <div className="sheet-actions">
        <button className="btn ghost" onClick={onClose}>Close</button>
        <button className="btn primary" disabled={busy || !file} onClick={run}>{busy ? <Icon.spinner /> : <Icon.upload />} Load people</button>
      </div>
    </section>
  )
}

const isoDay = (d: Date) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10)

// Out of office set by an admin for someone who can't (sudden leave, a forgotten holiday).
function AwayPanel({ person, onClose }: { person: AdminPerson; onClose: () => void }) {
  const today = isoDay(new Date())
  const [loaded, setLoaded] = useState(false)
  const [current, setCurrent] = useState<Away | null>(null)
  const [from, setFrom] = useState(today)
  const [to, setTo] = useState(today)
  const [who, setWho] = useState<{ id: string; name: string } | null>(null)
  const [q, setQ] = useState('')
  const [matches, setMatches] = useState<{ id: string; name: string }[]>([])
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [done, setDone] = useState('')

  useEffect(() => {
    api.userAway(person.id).then((a) => {
      setCurrent(a)
      if (a) { setFrom(a.startsOn); setTo(a.endsOn); setWho({ id: a.delegateId, name: a.delegateName }); setNote(a.note || '') }
      setLoaded(true)
    }).catch((e) => { setError(e.message); setLoaded(true) })
  }, [person.id])
  useEffect(() => {
    if (q.trim().length < 2) { setMatches([]); return }
    const live = { current: true }
    const t = window.setTimeout(() => api.users({ q: q.trim(), active: true, limit: 6 })
      .then(whileLive(live, (r) => setMatches(r.people.filter((x) => x.id !== person.id)))).catch(whileLive(live, () => setMatches([]))), 250)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [q, person.id])

  const save = async () => {
    if (!who) return
    setBusy(true)
    setError('')
    try {
      const a = await api.setUserAway(person.id, { startsOn: from, endsOn: to, delegate: who.id, note })
      setCurrent(a)
      haptic('success')
      setDone(a.now ? `${person.name} is out of office now; their open tasks went to ${who.name}.` : `Saved. From ${from}, ${person.name}'s tasks go to ${who.name}.`)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  const end = async () => {
    setBusy(true)
    try {
      await api.cancelUserAway(person.id)
      setCurrent(null)
      setDone(`Ended. New tasks go to ${person.name} again.`)
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="sheet glass" aria-labelledby="away-h">
      <div className="sheet-head">
        <span className="sheet-icon"><Icon.clock /></span>
        <div><h3 className="h" id="away-h" style={{ fontSize: 22 }}>Out of office for {person.name}</h3>
          <div className="muted small">Tasks they have move to the person covering when it starts; new ones go straight to them until it ends. They get a notice.</div></div>
      </div>
      {!loaded ? <div className="muted small">Loading…</div> : (
        <>
          {current && <Callout kind="info">{current.now ? 'Away now' : `Away from ${current.startsOn}`} until {current.endsOn}; {current.delegateName} covers.</Callout>}
          <div className="fields two">
            <div className="field"><label htmlFor="aw-from">From</label><input id="aw-from" className="input" type="date" value={from} min={today} onChange={(e) => setFrom(e.target.value)} /></div>
            <div className="field"><label htmlFor="aw-to">Until (last day away)</label><input id="aw-to" className="input" type="date" value={to} min={from} onChange={(e) => setTo(e.target.value)} /></div>
          </div>
          <div className="field"><label htmlFor="aw-who">Who covers</label>
            {who ? <div className="assign-matches"><span className="chip-btn on">{who.name} <span className="mono muted">{who.id}</span></span>
              <button type="button" className="btn ghost sm" onClick={() => setWho(null)}>Change</button></div>
              : <input id="aw-who" className="input" placeholder="Name or login" value={q} onChange={(e) => setQ(e.target.value)} />}
            {!who && matches.length > 0 && (
              <div className="assign-matches">{matches.map((m) => <button key={m.id} type="button" className="chip-btn" onClick={() => { setWho(m); setQ('') }}>{m.name} <span className="mono muted">{m.id}</span></button>)}</div>
            )}
          </div>
          <div className="field"><label htmlFor="aw-note">Note <span className="muted small">(optional, shown with handed-over tasks)</span></label>
            <input id="aw-note" className="input" maxLength={200} value={note} onChange={(e) => setNote(e.target.value)} /></div>
        </>
      )}
      {error && <div className="field-error" role="alert"><Icon.alert />{error}</div>}
      {done && <div className="small" role="status" style={{ marginTop: 8 }}>{done}</div>}
      <div className="sheet-actions">
        <button className="btn ghost" onClick={onClose}>Close</button>
        {current && <button className="btn ghost" disabled={busy} onClick={end}>End it now</button>}
        <button className="btn primary" disabled={busy || !who || !from || !to} onClick={save}>{busy ? <Icon.spinner /> : <Icon.check />} Save</button>
      </div>
    </section>
  )
}
