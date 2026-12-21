import { FormEvent, useEffect, useState } from 'react'
import { api, ApiError, Me } from './api'
import { BrandMark, Callout, Icon, ThemeSwitch, haptic } from './ui'

// The sign-in screen, and the screen for choosing a new password (first sign-in, or after a reset).
export function SignIn({ onSignedIn }: { onSignedIn: (me: Me) => void }) {
  const [login, setLogin] = useState('')
  const [password, setPassword] = useState('')
  // A company sign-in that failed comes back with ?sso_error=...; show it once and tidy the address.
  const [error, setError] = useState(() => new URLSearchParams(window.location.search).get('sso_error') || '')
  useEffect(() => {
    if (window.location.search.includes('sso_error')) window.history.replaceState(null, '', window.location.pathname + window.location.hash)
  }, [])
  const [busy, setBusy] = useState(false)
  const [options, setOptions] = useState<{ sso: boolean; passwordLogin: boolean; oidc?: boolean; oidcLabel?: string | null; workspace?: string | null }>({ sso: false, passwordLogin: true })
  useEffect(() => { api.authOptions().then(setOptions).catch(() => {}) }, [])

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      const r = await api.login(login.trim(), password)
      haptic('success')
      onSignedIn(r.me)
    } catch (err) {
      haptic('warn')
      setError((err as ApiError).message)
      setBusy(false)
    }
  }

  return (
    <div className="auth-page">
      <div className="auth-theme"><ThemeSwitch /></div>
      <form className="auth-card glass enter" onSubmit={submit}>
        <div className="auth-brand"><BrandMark /><span className="brand-name">Workflow God</span></div>
        {options.workspace && <div className="eyebrow">{options.workspace}</div>}
        <h1 className="display auth-title">Sign <em>in</em>.</h1>
        <p className="lede">{options.passwordLogin ? 'Use your user id or email address.' : 'Sign in with your company account.'}</p>
        {options.sso && (
          <a className={'btn auth-go' + (options.passwordLogin ? '' : ' primary')} href="/api/auth/sso"><Icon.shield /> Sign in with your company account</a>
        )}
        {options.oidc && !options.sso && (
          <a className={'btn auth-go' + (options.passwordLogin ? '' : ' primary')} href="/api/auth/oidc/start"><Icon.shield /> {options.oidcLabel || 'Sign in with your company account'}</a>
        )}
        {(options.sso || options.oidc) && options.passwordLogin && <div className="auth-or muted small">or with a Workflow God password</div>}
        {options.passwordLogin && <>
        <div className="field">
          <label htmlFor="login">User id or email</label>
          <input id="login" type="text" autoComplete="username" autoFocus value={login} onChange={(e) => setLogin(e.target.value)} />
        </div>
        <div className="field">
          <label htmlFor="password">Password</label>
          <input id="password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        <button className="btn primary auth-go" disabled={busy || !login || !password}>{busy ? <Icon.spinner /> : <Icon.lock />} Sign in</button>
        <p className="muted small auth-foot">Forgot your password? An admin can reset it for you.</p>
        </>}
        {!options.passwordLogin && error && <Callout kind="error">{error}</Callout>}
      </form>
    </div>
  )
}

export function ChoosePassword({ me, onDone, onSignOut }: { me: Me | null; onDone: (me: Me) => void; onSignOut: () => void }) {
  const [current, setCurrent] = useState('')
  const [password, setPassword] = useState('')
  const [again, setAgain] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const mismatch = again.length > 0 && again !== password

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    if (password !== again) return
    setBusy(true)
    setError('')
    try {
      const m = await api.changePassword(current, password)
      haptic('success')
      onDone(m)
    } catch (err) {
      haptic('warn')
      setError((err as ApiError).message)
      setBusy(false)
    }
  }

  return (
    <div className="auth-page">
      <form className="auth-card glass enter" onSubmit={submit}>
        <div className="auth-brand"><BrandMark /><span className="brand-name">Workflow God</span></div>
        <h1 className="display auth-title">Choose a <em>password</em>.</h1>
        <p className="lede">{me ? `Welcome, ${me.name.split(' ')[0]}. ` : ''}Pick a password only you know before you carry on. At least 10 characters, with letters and numbers or symbols.</p>
        <div className="field">
          <label htmlFor="current">The password you were given</label>
          <input id="current" type="password" autoComplete="current-password" autoFocus value={current} onChange={(e) => setCurrent(e.target.value)} />
        </div>
        <div className="field">
          <label htmlFor="new">New password</label>
          <input id="new" type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} />
        </div>
        <div className={'field' + (mismatch ? ' has-error' : '')}>
          <label htmlFor="again">New password again</label>
          <input id="again" type="password" autoComplete="new-password" value={again} onChange={(e) => setAgain(e.target.value)} />
          {mismatch && <div className="field-error"><Icon.alert />The two don't match yet</div>}
        </div>
        {error && <Callout kind="error">{error}</Callout>}
        <button className="btn primary auth-go" disabled={busy || !current || !password || password !== again}>{busy ? <Icon.spinner /> : <Icon.check />} Save password</button>
        <button type="button" className="btn ghost auth-go" onClick={onSignOut}>Sign out</button>
      </form>
    </div>
  )
}
