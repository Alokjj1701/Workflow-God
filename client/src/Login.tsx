import { FormEvent, KeyboardEvent, useEffect, useRef, useState } from 'react'
import { api, ApiError, Me } from './api'
import { BrandMark, Callout, Icon, ThemeSwitch, haptic } from './ui'

// The sign-in screen, and the screen for choosing a new password (first sign-in, or after a reset).
export function SignIn({ onSignedIn, ended }: { onSignedIn: (me: Me) => void; ended?: boolean }) {
  const [login, setLogin] = useState('')
  const [password, setPassword] = useState('')
  // A company sign-in that failed comes back with ?sso_error=...; show it once and tidy the address.
  const [error, setError] = useState(() => new URLSearchParams(window.location.search).get('sso_error') || '')
  useEffect(() => {
    if (window.location.search.includes('sso_error')) window.history.replaceState(null, '', window.location.pathname + window.location.hash)
  }, [])
  const [busy, setBusy] = useState(false)
  const passwordRef = useRef<HTMLInputElement>(null)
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
      // Try again from the password, keeping the user id.
      setPassword('')
      window.setTimeout(() => passwordRef.current?.focus(), 0)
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
        {ended && <Callout kind="info">You were signed out, after a while without use or from another device. Sign in to carry on; answers you were typing into a task were kept.</Callout>}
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
        <PasswordField id="password" label="Password" autoComplete="current-password" value={password} onChange={setPassword} inputRef={passwordRef} />
        {error && <Callout kind="error">{error}</Callout>}
        <button className="btn primary auth-go" disabled={busy || !login || !password}>{busy ? <Icon.spinner /> : <Icon.lock />} Sign in</button>
        <p className="muted small auth-foot">Forgot your password? An admin can reset it for you.</p>
        </>}
        {!options.passwordLogin && error && <Callout kind="error">{error}</Callout>}
      </form>
    </div>
  )
}

/** First sign-in or after a reset (must choose before carrying on), or, with onCancel, changing it from the account menu. */
export function ChoosePassword({ me, onDone, onSignOut, onCancel }: { me: Me | null; onDone: (me: Me) => void; onSignOut?: () => void; onCancel?: () => void }) {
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
    <div className={onCancel ? 'auth-inline' : 'auth-page'}>
      <form className="auth-card glass enter" onSubmit={submit}>
        {!onCancel && <div className="auth-brand"><BrandMark /><span className="brand-name">Workflow God</span></div>}
        <h1 className="display auth-title">{onCancel ? <>Change your <em>password</em>.</> : <>Choose a <em>password</em>.</>}</h1>
        <p className="lede">{onCancel
          ? 'At least 10 characters, with letters and numbers or symbols. Anywhere else you are signed in is signed out; this screen stays signed in.'
          : `${me ? `Welcome, ${me.name.split(' ')[0]}. ` : ''}Pick a password only you know before you carry on. At least 10 characters, with letters and numbers or symbols.`}</p>
        <PasswordField id="current" label={onCancel ? 'Your current password' : 'The password you were given'} autoComplete="current-password" autoFocus value={current} onChange={setCurrent} />
        <PasswordField id="new" label="New password" autoComplete="new-password" value={password} onChange={setPassword}
          hint={password.length === 0 ? undefined : password.length < 10 ? `${10 - password.length} more ${10 - password.length === 1 ? 'character' : 'characters'} to go` : 'Long enough'} />
        <PasswordField id="again" label="New password again" autoComplete="new-password" value={again} onChange={setAgain}
          error={mismatch ? "The two don't match yet" : undefined} />
        {error && <Callout kind="error">{error}</Callout>}
        <button className="btn primary auth-go" disabled={busy || !current || !password || password !== again}>{busy ? <Icon.spinner /> : <Icon.check />} Save password</button>
        {onCancel ? <button type="button" className="btn ghost auth-go" onClick={onCancel}>Cancel</button>
          : <button type="button" className="btn ghost auth-go" onClick={onSignOut}>Sign out</button>}
      </form>
    </div>
  )
}

// A password box with a Show button, and a note when Caps Lock is on, since a password typed in
// capitals is the most common reason a right password is refused.
function PasswordField({ id, label, value, onChange, autoComplete, autoFocus, hint, error, inputRef }: {
  id: string; label: string; value: string; onChange: (v: string) => void; autoComplete: string; autoFocus?: boolean
  hint?: string; error?: string; inputRef?: React.RefObject<HTMLInputElement>
}) {
  const [shown, setShown] = useState(false)
  const [caps, setCaps] = useState(false)
  const checkCaps = (e: KeyboardEvent<HTMLInputElement>) => setCaps(e.getModifierState?.('CapsLock') ?? false)
  const note = error || (caps ? 'Caps Lock is on' : hint)
  return (
    <div className={'field' + (error ? ' has-error' : '')}>
      <label htmlFor={id}>{label}</label>
      <div className="password-box">
        <input id={id} ref={inputRef} type={shown ? 'text' : 'password'} autoComplete={autoComplete} autoFocus={autoFocus} value={value}
          spellCheck={false} autoCapitalize="none" aria-describedby={note ? id + '-note' : undefined}
          onChange={(e) => onChange(e.target.value)} onKeyDown={checkCaps} onKeyUp={checkCaps} onBlur={() => setCaps(false)} />
        <button type="button" className="password-show" aria-label={shown ? 'Hide password' : 'Show password'} aria-pressed={shown} onClick={() => setShown(!shown)}>
          <Icon.eye /> <span>{shown ? 'Hide' : 'Show'}</span>
        </button>
      </div>
      {note && <div id={id + '-note'} className={error ? 'field-error' : 'muted small password-note'} aria-live="polite">{error && <Icon.alert />}{note}</div>}
    </div>
  )
}
