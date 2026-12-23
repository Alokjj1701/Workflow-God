import { useEffect, useState } from 'react'
import { api, Me } from './api'
import { Callout, Icon, haptic, whileLive } from './ui'

const iso = (d: Date) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10)
const nice = (day: string) => new Date(day + 'T00:00:00').toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'long' })

// Out of office: from and to which day, and who looks after your tasks meanwhile. Tasks you have
// move to them when it starts, and new ones go straight to them until it ends.
export default function AwayPage({ me, onChange }: { me: Me; onChange: (m: Me) => void }) {
  const today = iso(new Date())
  const [from, setFrom] = useState(me.away?.startsOn || today)
  const [to, setTo] = useState(me.away?.endsOn || today)
  const [who, setWho] = useState<{ id: string; name: string } | null>(me.away ? { id: me.away.delegateId, name: me.away.delegateName } : null)
  const [q, setQ] = useState('')
  const [matches, setMatches] = useState<{ id: string; name: string }[]>([])
  const [note, setNote] = useState(me.away?.note || '')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [done, setDone] = useState('')

  useEffect(() => {
    if (q.trim().length < 2) { setMatches([]); return }
    const live = { current: true }
    const t = window.setTimeout(() => api.people(q.trim()).then(whileLive(live, (p) => setMatches(p.filter((x) => x.id !== me.id)))).catch(whileLive(live, () => setMatches([]))), 250)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [q, me.id])

  const save = async () => {
    if (!who) return
    setBusy(true)
    setError('')
    try {
      const m = await api.setAway({ startsOn: from, endsOn: to, delegate: who.id, note })
      onChange(m)
      haptic('success')
      setDone(m.away?.now ? `You're out of office. Your open tasks went to ${who.name}.` : `Saved. From ${nice(from)}, your tasks go to ${who.name}.`)
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  const cancel = async () => {
    setBusy(true)
    try {
      onChange(await api.cancelAway())
      haptic('success')
      setDone('Welcome back. New tasks come to you again. Tasks already handed over stay with the person who covered.')
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="enter">
      <a className="crumb" href="#/"><Icon.back /> My work</a>
      <section className="hero" style={{ paddingTop: 18 }}>
        <div className="eyebrow">Out of office</div>
        <h1 className="display">Away for a <em>while</em>?</h1>
        <p className="lede">Pick the days and who looks after your tasks. When your time away starts, tasks you have move to them, and new tasks for you go straight to them until you're back.</p>
      </section>
      {me.away && (
        <div className="callouts" style={{ marginBottom: 14 }}>
          <Callout kind="info">{me.away.now ? 'You are away' : `You will be away from ${nice(me.away.startsOn)}`} until {nice(me.away.endsOn)}. {me.away.delegateName} covers.</Callout>
        </div>
      )}
      <section className="card glass">
        <div className="fields two">
          <div className="field"><label htmlFor="away-from">First day away</label>
            <input id="away-from" type="date" value={from} min={today} onChange={(e) => { setFrom(e.target.value); if (e.target.value > to) setTo(e.target.value) }} /></div>
          <div className="field"><label htmlFor="away-to">Last day away</label>
            <input id="away-to" type="date" value={to} min={from} onChange={(e) => setTo(e.target.value)} /></div>
        </div>
        <div className="field">
          <label htmlFor="away-who">Who looks after your tasks</label>
          {who ? (
            <div className="file-field"><span className="file-chip"><Icon.user /> {who.name} <span className="mono muted small">{who.id}</span>
              <button type="button" aria-label="Pick someone else" onClick={() => setWho(null)}><Icon.x /></button></span></div>
          ) : (
            <>
              <input id="away-who" className="input" placeholder="Type a name" value={q} onChange={(e) => setQ(e.target.value)} />
              {matches.length > 0 && (
                <div className="assign-matches" style={{ marginTop: 6 }}>
                  {matches.map((m) => <button key={m.id} type="button" className="chip-btn" onClick={() => { setWho(m); setQ('') }}>{m.name} <span className="mono muted">{m.id}</span></button>)}
                </div>
              )}
            </>
          )}
          <div className="help">They need to be able to do your kind of work; tasks for your teams stay in the team queues.</div>
        </div>
        <div className="field">
          <label htmlFor="away-note">Note <span className="muted small">(optional, for the history)</span></label>
          <input id="away-note" className="input" value={note} maxLength={300} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Annual leave" />
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        {done && <div className="callout" style={{ marginTop: 10 }}><Icon.check /> {done}</div>}
        <div className="sheet-actions" style={{ marginTop: 14 }}>
          {me.away && <button className="btn ghost" disabled={busy} onClick={cancel}>I'm back</button>}
          <button className="btn primary" disabled={busy || !who || !from || !to} onClick={save}>{busy ? <Icon.spinner /> : <Icon.check />} {me.away ? 'Update' : 'Set out of office'}</button>
        </div>
      </section>
    </div>
  )
}
