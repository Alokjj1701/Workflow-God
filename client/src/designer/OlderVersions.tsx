import { useEffect, useState } from 'react'
import { api, UpgradePlan } from '../api'
import { Callout, Icon, haptic } from '../ui'

const KIND: Record<string, [string, string]> = {
  SMALL: ['good', 'Small'],
  NEEDS_CARE: ['warn', 'Needs care'],
  BIG: ['bad', 'Big'],
}

// Running cases on older versions of the app: what changed since, how many can safely move,
// and a button to move them. Cases that already reached a changed task stay where they are.
export default function OlderVersions({ appKey, bump }: { appKey: string; bump: number }) {
  const [plan, setPlan] = useState<UpgradePlan | null>(null)
  const [open, setOpen] = useState<number | null>(null)
  const [busy, setBusy] = useState<number | null>(null)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')

  const load = () => api.upgradePlan(appKey).then(setPlan).catch((e) => setError(e.message))
  useEffect(() => { setMessage(''); load() }, [appKey, bump])

  if (error) return <Callout kind="error">{error}</Callout>
  if (!plan || plan.versions.length === 0) return message ? <div className="callout"><Icon.check /> {message}</div> : null
  const total = plan.versions.reduce((n, v) => n + v.cases, 0)

  const moveAll = async (version: number) => {
    setBusy(version)
    setError('')
    try {
      const r = await api.moveAll(appKey, version)
      haptic('success')
      setMessage(`Moved ${r.moved} ${r.moved === 1 ? 'case' : 'cases'} to version ${plan.currentVersion}.` + (r.kept ? ` ${r.kept} stay on version ${version}.` : ''))
      await load()
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(null)
    }
  }

  return (
    <section className="glass card older-versions">
      <div className="section-head">
        <h2 className="h" style={{ fontSize: 22 }}>Running cases on older versions<span className="count">{String(total).padStart(2, '0')}</span></h2>
        <span className="muted small">New cases start on version {plan.currentVersion}</span>
      </div>
      {message && <div className="callout" style={{ marginBottom: 12 }}><Icon.check /> {message}</div>}
      <div className="rows">
        {plan.versions.map((v) => {
          const [tone, label] = KIND[v.overall] || ['quiet', v.overall]
          return (
            <div key={v.version} className="version-row">
              <div className="row-item" onClick={() => setOpen(open === v.version ? null : v.version)} role="button" aria-expanded={open === v.version}>
                <span className="num">v{v.version}</span>
                <span className="row-main">
                  <div className="row-title">{v.cases} running {v.cases === 1 ? 'case' : 'cases'} <span className={'status ' + tone}>{label}</span></div>
                  <div className="row-sub">{v.overall === 'BIG' ? 'They finish on this version.' : `${v.movable} can move now${v.cases - v.movable ? `, ${v.cases - v.movable} already reached a changed task` : ''}.`}</div>
                </span>
                {v.movable > 0 && (
                  <button className="btn sm primary" disabled={busy !== null} onClick={(e) => { e.stopPropagation(); moveAll(v.version) }}>
                    {busy === v.version ? <Icon.spinner /> : <Icon.arrow />} Move {v.movable}
                  </button>
                )}
                <span className="arrow"><Icon.chevron /></span>
              </div>
              {open === v.version && (
                <div className="version-detail">
                  <p className="muted small">{v.advice}</p>
                  <ul className="tl-changes">{v.changes.map((c, i) => <li key={i}><span className={'status ' + (KIND[c.kind]?.[0] || 'quiet')}>{KIND[c.kind]?.[1] || c.kind}</span> {c.sentence}</li>)}</ul>
                  {v.blocked.length > 0 && (
                    <>
                      <div className="eyebrow" style={{ margin: '14px 0 8px' }}>Staying on v{v.version}</div>
                      <ul className="blocked-list">
                        {v.blocked.map((b) => <li key={b.id}><a href={`#/cases/${b.id}`}>#{b.number} {b.title}</a><span className="muted small">{b.reason}</span></li>)}
                      </ul>
                    </>
                  )}
                </div>
              )}
            </div>
          )
        })}
      </div>
    </section>
  )
}
