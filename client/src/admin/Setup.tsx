import { useEffect, useState } from 'react'
import { currencySign } from '../money'
import { api, Me, SetupStatus, SetupStep } from '../api'
import { Callout, Icon, Skeleton, haptic } from '../ui'

const ACTION: Record<string, string> = {
  you: 'Edit my details',
  people: 'Add people',
  teams: 'Set up teams',
  workflow: 'New workflow',
  try: 'Start a case',
}

const signInAddress = () => window.location.origin + window.location.pathname

// The first-time set-up checklist. Each step ticks itself off from what's in the workspace,
// so it stays right however the admin got there.
export default function SetupPage({ me, onSaved }: { me: Me; onSaved: (s: SetupStatus) => void }) {
  const [s, setS] = useState<SetupStatus | null>(null)
  const [error, setError] = useState('')
  useEffect(() => { api.setup().then(setS).catch((e) => setError(e.message)) }, [])
  const next = s?.steps.find((x) => !x.done)

  return (
    <div className="enter">
      <section className="hero">
        <div className="eyebrow">Admin</div>
        <h1 className="display">Set up <em>{s?.workspace || 'your workspace'}</em></h1>
        <p className="lede">A few short steps get your team from an empty workspace to real work. Do them in any order; each one ticks itself off when it's done.</p>
        {s && <div className="hero-meta"><span><b>{s.done}</b>of {s.total} done</span>{s.hidden && <span>Hidden from your home screen</span>}</div>}
      </section>
      {error && <Callout kind="error">{error}</Callout>}
      {!s ? <section className="card glass"><Skeleton rows={6} /></section> : (
        <section className="card glass">
          <Progress done={s.done} total={s.total} />
          <ol className="setup-list">
            {s.steps.map((step, i) => (
              <li key={step.key} className={'setup-step' + (step.done ? ' done' : '') + (next?.key === step.key ? ' next' : '')}>
                <span className="setup-num" aria-hidden="true">{step.done ? <Icon.check /> : i + 1}</span>
                <div className="setup-body">
                  <div className="row-title">{step.title}<span className="sr-only">{step.done ? ' (done)' : ' (not done yet)'}</span></div>
                  <div className="muted small">{step.why}</div>
                  {step.detail && <div className="small setup-detail">{step.detail}</div>}
                  {step.key === 'name' && <NameForm current={s.workspace} onSaved={(n) => { setS(n); onSaved(n) }} />}
                  {step.key === 'name' && <CurrencyForm current={s.currency} onSaved={(n) => { setS(n); onSaved(n) }} />}
                  {step.key === 'invite' && <InviteText workspace={s.workspace} from={me.name} />}
                </div>
                {step.link && ACTION[step.key] && (
                  <a className={'btn sm' + (next?.key === step.key ? ' primary' : '')} href={step.link}>{ACTION[step.key]} <Icon.arrow /></a>
                )}
              </li>
            ))}
          </ol>
          <div className="sheet-actions">
            {s.done === s.total
              ? <span className="muted small">All done. Your team is ready to go.</span>
              : <span className="muted small">You can come back here any time from your account menu.</span>}
            <button className="btn ghost" onClick={() => api.updateSetup({ hidden: !s.hidden }).then(setS).catch((e) => setError(e.message))}>
              {s.hidden ? 'Show on my home screen' : 'Hide from my home screen'}
            </button>
          </div>
        </section>
      )}
    </div>
  )
}

// The small version on an admin's home screen: how far along, and the next step.
export function SetupCard() {
  const [s, setS] = useState<SetupStatus | null>(null)
  useEffect(() => { api.setup().then(setS).catch(() => setS(null)) }, [])
  if (!s || s.hidden || s.done === s.total) return null
  const next = s.steps.find((x) => !x.done) as SetupStep
  return (
    <section className="card glass setup-card" aria-labelledby="setup-h">
      <div className="section-head">
        <div>
          <h2 className="h" id="setup-h">Set up your workspace</h2>
          <div className="muted small">{s.done} of {s.total} done. Next: {next.title.toLowerCase()}.</div>
        </div>
        <div className="toolbar" style={{ margin: 0 }}>
          <a className="btn primary sm" href="#/admin/setup">Continue <Icon.arrow /></a>
          <button className="btn ghost sm" onClick={() => api.updateSetup({ hidden: true }).then(setS).catch(() => {})}>Hide</button>
        </div>
      </div>
      <Progress done={s.done} total={s.total} />
    </section>
  )
}

function Progress({ done, total }: { done: number; total: number }) {
  return (
    <div className="setup-progress" role="progressbar" aria-label="Set-up progress" aria-valuemin={0} aria-valuemax={total} aria-valuenow={done}>
      <span style={{ width: `${Math.round((done / total) * 100)}%` }} />
    </div>
  )
}

function NameForm({ current, onSaved }: { current: string | null; onSaved: (s: SetupStatus) => void }) {
  const [name, setName] = useState(current || '')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const save = async () => {
    setBusy(true)
    setError('')
    try {
      onSaved(await api.updateSetup({ workspace: name }))
      haptic('success')
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <form className="setup-inline" onSubmit={(e) => { e.preventDefault(); save() }}>
      <label className="sr-only" htmlFor="ws-name">Workspace name</label>
      <input id="ws-name" className="input sm" maxLength={60} value={name} placeholder="e.g. Acme Operations" onChange={(e) => setName(e.target.value)} />
      <button className="btn sm" disabled={busy || name.trim().length < 2 || name.trim() === current}>{busy ? <Icon.spinner /> : <Icon.check />} {current ? 'Rename' : 'Save'}</button>
      {error && <div className="field-error" role="alert">{error}</div>}
    </form>
  )
}

// The currencies most teams count in. Any other three-letter code a server already uses stays on the list.
const CURRENCIES = ['INR', 'USD', 'EUR', 'GBP', 'AED', 'SGD', 'AUD', 'CAD', 'JPY', 'CHF', 'CNY', 'HKD', 'NZD', 'ZAR', 'BRL', 'MXN', 'SAR', 'SEK', 'NOK', 'DKK', 'PLN', 'IDR', 'MYR', 'PHP', 'THB', 'KRW']

function currencyName(code: string) {
  try {
    return new Intl.DisplayNames(undefined, { type: 'currency' }).of(code) || code
  } catch {
    return code
  }
}

function CurrencyForm({ current, onSaved }: { current: string; onSaved: (s: SetupStatus) => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const codes = CURRENCIES.includes(current) ? CURRENCIES : [current, ...CURRENCIES]
  const save = async (code: string) => {
    setBusy(true)
    setError('')
    try {
      onSaved(await api.updateSetup({ currency: code }))
      haptic('success')
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <div className="setup-inline">
      <label className="small muted" htmlFor="ws-currency">Money fields count in</label>
      <select id="ws-currency" className="input sm" value={current} disabled={busy} onChange={(e) => save(e.target.value)}>
        {codes.map((c) => <option key={c} value={c}>{currencySign(c)} {currencyName(c)} ({c})</option>)}
      </select>
      {busy && <Icon.spinner />}
      {error && <div className="field-error" role="alert">{error}</div>}
    </div>
  )
}

function InviteText({ workspace, from }: { workspace: string | null; from: string }) {
  const [copied, setCopied] = useState(false)
  const text = `${workspace || 'Workflow God'} is ready for you. Sign in at ${signInAddress()} with your email address and the temporary password I've sent you separately. You'll choose your own password the first time. Your tasks are on the first screen you see.\n\n${from.split(' ')[0]}`
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text)
      setCopied(true)
      haptic('success')
      window.setTimeout(() => setCopied(false), 2500)
    } catch {
      setCopied(false)
    }
  }
  return (
    <div className="setup-invite">
      <div className="muted small">A message you can send them. Send each person's temporary password on its own, not in the same message.</div>
      <textarea className="input" rows={4} readOnly value={text} aria-label="Message to send" onFocus={(e) => e.currentTarget.select()} />
      <button type="button" className="btn sm" onClick={copy}>{copied ? <Icon.check /> : <Icon.copy />} {copied ? 'Copied' : 'Copy the message'}</button>
    </div>
  )
}
