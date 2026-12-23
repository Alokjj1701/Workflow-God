import { useEffect, useState } from 'react'
import { api, Me, Report } from '../api'
import { Callout, Empty, Icon, Skeleton, ago } from '../ui'
import { askFirst } from '../confirm'

const day = (d: string) => new Date(d + 'T00:00:00').toLocaleDateString(undefined, { day: 'numeric', month: 'short' })

// Where work stands in one app: cases, how long they take, where open tasks wait, and weekly flow.
export default function Reports({ me }: { me: Me }) {
  const [app, setApp] = useState(me.apps[0]?.key || '')
  const [r, setR] = useState<Report | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    setR(null)
    api.report(app || undefined).then((x) => { setR(x); setError('') }).catch((e) => setError(e.message))
  }, [app])

  return (
    <div className="enter">
      <section className="hero">
        <div className="eyebrow">Admin</div>
        <h1 className="display">Reports</h1>
        <p className="lede">Where work stands: running cases, how long cases take, which tasks and teams have work waiting, and what is overdue.</p>
        {r && <div className="hero-meta"><span>Read {ago(r.at)}</span></div>}
      </section>
      {me.apps.length > 1 && (
        <div className="filter-chips" role="group" aria-label="Workflow">
          {me.apps.map((a) => <button key={a.key} className={'tag chip-btn' + (app === a.key ? ' on' : '')} aria-pressed={app === a.key} onClick={() => setApp(a.key)}>{a.name}</button>)}
        </div>
      )}
      {error && <Callout kind="error">{error}</Callout>}
      {!r ? <div className="card glass"><Skeleton rows={5} /></div> : (
        <>
          {r.totals.running === 0 && r.totals.completed === 0 && r.totals.rejected === 0 && r.totals.startedLast30 === 0 && (
            <Callout kind="note">No cases for this workflow yet. These figures fill in as people start and finish cases; you can start one from your home screen to try it.</Callout>
          )}
          <div className="stat-grid">
            <Stat label="Running cases" value={r.totals.running} />
            <Stat label="Open tasks" value={r.totals.openTasks} sub={r.totals.overdueTasks ? `${r.totals.overdueTasks} overdue` : 'none overdue'} hot={r.totals.overdueTasks > 0} />
            <Stat label="Finished in 30 days" value={r.totals.completedLast30} sub={`${r.totals.startedLast30} started`} />
            <Stat label="Typical case takes" value={r.totals.medianDays === null ? '–' : r.totals.medianDays} unit={r.totals.medianDays === null ? '' : 'days'} sub={`${r.totals.completed} finished, ${r.totals.rejected} rejected in all`} />
          </div>
          <section className="card glass">
            <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>Cases each week</h2></div>
            <WeekChart weeks={r.weeks} />
          </section>
          <div className="grid-2">
            <section className="card glass">
              <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>Where tasks are waiting</h2></div>
              {r.tasks.length === 0 ? <Empty title="No open tasks" /> : (
                <div className="grid-scroll"><table className="grid read report-table">
                  <thead><tr><th scope="col">Task</th><th scope="col" className="num-col">Open</th><th scope="col" className="num-col">Overdue</th><th scope="col" className="num-col">Oldest</th><th scope="col" className="num-col">Usually takes</th></tr></thead>
                  <tbody>{r.tasks.map((t) => (
                    <tr key={t.taskKey}>
                      <td>{t.number !== null && <span className="mono muted">{String(t.number).padStart(2, '0')} </span>}{t.title}</td>
                      <td className="num-col mono">{t.open}</td>
                      <td className={'num-col mono' + (t.overdue ? ' hot' : '')}>{t.overdue || '–'}</td>
                      <td className="num-col mono">{t.oldestDays === null ? '–' : `${t.oldestDays} d`}</td>
                      <td className="num-col mono">{t.averageHours === null ? '–' : t.averageHours < 48 ? `${t.averageHours} h` : `${Math.round(t.averageHours / 2.4) / 10} d`}</td>
                    </tr>))}</tbody>
                </table></div>
              )}
            </section>
            <section className="card glass">
              <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>By team</h2></div>
              {r.teams.length === 0 ? <Empty title="No open tasks" /> : (
                <div className="grid-scroll"><table className="grid read report-table">
                  <thead><tr><th scope="col">Team</th><th scope="col" className="num-col">Open</th><th scope="col" className="num-col">Not taken</th><th scope="col" className="num-col">Overdue</th></tr></thead>
                  <tbody>{r.teams.map((t) => (
                    <tr key={t.team}><td>{t.team}</td><td className="num-col mono">{t.open}</td><td className="num-col mono">{t.waiting}</td>
                      <td className={'num-col mono' + (t.overdue ? ' hot' : '')}>{t.overdue || '–'}</td></tr>))}</tbody>
                </table></div>
              )}
            </section>
          </div>
        </>
      )}
      <Records app={app} />
    </div>
  )
}

// Taking records out (CSV of cases) and how long finished cases are kept.
function Records({ app }: { app: string }) {
  const [status, setStatus] = useState('')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [ret, setRet] = useState<{ days: number; on: boolean; dueNow: number; oldestFinished: string | null; onHold: number } | null>(null)
  const [msg, setMsg] = useState('')
  const [busy, setBusy] = useState(false)
  useEffect(() => { api.retention().then(setRet).catch(() => setRet(null)) }, [])
  const runNow = async () => {
    if (!ret || !(await askFirst({ title: `Remove ${ret.dueNow} finished ${ret.dueNow === 1 ? 'case' : 'cases'}?`, body: `Cases finished more than ${ret.days} days ago go, with their history and files. Cases on hold stay. This can't be undone.`, action: 'Remove them', danger: true }))) return
    setBusy(true)
    try {
      const r = await api.runRetention()
      setMsg(`Removed ${r.removed} finished ${r.removed === 1 ? 'case' : 'cases'}.`)
      setRet(await api.retention())
    } catch (e) {
      setMsg((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <section className="card glass">
      <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>Records</h2></div>
      <div className="case-filters" style={{ marginBottom: 10 }}>
        <select className="input sm" value={status} onChange={(e) => setStatus(e.target.value)} aria-label="Status">
          <option value="">Any status</option><option value="ACTIVE">In progress</option><option value="COMPLETED">Completed</option><option value="REJECTED">Rejected</option>
        </select>
        <label className="small muted">Started from <input className="input sm" type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
        <label className="small muted">to <input className="input sm" type="date" value={to} onChange={(e) => setTo(e.target.value)} /></label>
        <a className="btn sm" href={api.casesCsvUrl({ app: app || undefined, status: status || undefined, from: from || undefined, to: to || undefined })} download><Icon.upload /> Download cases as CSV</a>
      </div>
      {ret && (
        <p className="muted small" style={{ marginBottom: 0 }}>
          {ret.on
            ? <>Finished cases are removed {ret.days} days after they finish, with their history and files. {ret.dueNow > 0 ? `${ret.dueNow} ${ret.dueNow === 1 ? 'is' : 'are'} due now. ` : 'None are due now. '}
              {ret.dueNow > 0 && <button className="btn ghost sm" disabled={busy} onClick={runNow}><Icon.trash /> Remove them now</button>}</>
            : <>Finished cases are kept for ever. To remove them after a while, set <span className="mono">WG_RETENTION_FINISHED_CASE_DAYS</span> on the server.</>}
          {ret.onHold > 0 && <> {ret.onHold} {ret.onHold === 1 ? 'case is' : 'cases are'} on hold and never removed.</>}
        </p>
      )}
      {msg && <p className="small" role="status">{msg}</p>}
    </section>
  )
}

function Stat({ label, value, unit, sub, hot }: { label: string; value: number | string; unit?: string; sub?: string; hot?: boolean }) {
  return (
    <div className="glass stat-tile">
      <div className="eyebrow">{label}</div>
      <div className="stat-value">{value}{unit && <span className="stat-unit"> {unit}</span>}</div>
      {sub && <div className={'small' + (hot ? ' stat-hot' : ' muted')}>{sub}</div>}
    </div>
  )
}

// Started and finished cases per week: two thin bars per week, a legend, a tooltip on hover, and a table view.
function WeekChart({ weeks }: { weeks: Report['weeks'] }) {
  const [hover, setHover] = useState<number | null>(null)
  const [table, setTable] = useState(false)
  const W = 640, H = 200, padL = 34, padB = 26, padT = 10
  const max = Math.max(1, ...weeks.flatMap((w) => [w.started, w.completed]))
  const step = max <= 4 ? 1 : Math.ceil(max / 4)
  const top = Math.ceil(max / step) * step
  const y = (v: number) => padT + (H - padT - padB) * (1 - v / top)
  const slot = (W - padL) / weeks.length
  const bw = Math.min(14, slot / 4)
  const bar = (x: number, v: number) => {
    const y0 = y(0), y1 = y(v), r = Math.min(4, (y0 - y1) / 2, bw / 2)
    if (v <= 0) return ''
    return `M${x},${y0} V${y1 + r} Q${x},${y1} ${x + r},${y1} H${x + bw - r} Q${x + bw},${y1} ${x + bw},${y1 + r} V${y0} Z`
  }
  const ticks = Array.from({ length: Math.round(top / step) + 1 }, (_, i) => i * step)
  return (
    <div className="viz">
      <div className="viz-head">
        <div className="viz-legend"><span><i className="sw s1" /> Started</span><span><i className="sw s2" /> Finished</span></div>
        <button className="btn ghost sm" onClick={() => setTable(!table)}>{table ? 'Show chart' : 'Show as table'}</button>
      </div>
      {table ? (
        <table className="grid read report-table">
          <thead><tr><th scope="col">Week of</th><th scope="col" className="num-col">Started</th><th scope="col" className="num-col">Finished</th></tr></thead>
          <tbody>{weeks.map((w) => <tr key={w.weekOf}><td>{day(w.weekOf)}</td><td className="num-col mono">{w.started}</td><td className="num-col mono">{w.completed}</td></tr>)}</tbody>
        </table>
      ) : (
        <div className="viz-plot" onMouseLeave={() => setHover(null)}>
          <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Cases started and finished each week">
            {ticks.map((t) => (
              <g key={t}>
                <line x1={padL} x2={W} y1={y(t)} y2={y(t)} className={t === 0 ? 'viz-base' : 'viz-grid'} />
                <text x={padL - 8} y={y(t) + 4} className="viz-tick" textAnchor="end">{t}</text>
              </g>
            ))}
            {weeks.map((w, i) => {
              const cx = padL + slot * i + slot / 2
              return (
                <g key={w.weekOf}>
                  <path d={bar(cx - bw - 1, w.started)} className="viz-bar s1" />
                  <path d={bar(cx + 1, w.completed)} className="viz-bar s2" />
                  <text x={cx} y={H - 8} className="viz-tick" textAnchor="middle">{day(w.weekOf)}</text>
                  <rect x={padL + slot * i} y={0} width={slot} height={H - padB} fill="transparent" onMouseEnter={() => setHover(i)} onFocus={() => setHover(i)} tabIndex={0} aria-label={`Week of ${day(w.weekOf)}: ${w.started} started, ${w.completed} finished`} />
                </g>
              )
            })}
            {hover !== null && <rect x={padL + slot * hover} y={padT} width={slot} height={H - padT - padB} className="viz-hover" pointerEvents="none" />}
          </svg>
          {hover !== null && (
            <div className="viz-tip glass" style={{ left: `${((padL + slot * hover + slot / 2) / W) * 100}%` }}>
              <div className="small muted">Week of {day(weeks[hover].weekOf)}</div>
              <div><i className="sw s1" /> Started <b className="mono">{weeks[hover].started}</b></div>
              <div><i className="sw s2" /> Finished <b className="mono">{weeks[hover].completed}</b></div>
            </div>
          )}
        </div>
      )}
    </div>
  )
}
