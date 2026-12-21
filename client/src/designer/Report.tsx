import { useState } from 'react'
import { CheckView, DesignProblem } from '../api'
import { Icon } from '../ui'

const KIND: Record<string, [string, string]> = {
  SMALL: ['Small', 'good'],
  NEEDS_CARE: ['Needs care', 'warn'],
  BIG: ['Big', 'bad'],
}

/** The review panel: what changed in plain words, what's wrong, the saved walk-throughs, and publish. */
export default function Report({ check, checking, changed, error, publishing, onJump, onPublish, onClose, onPreview }: {
  check: CheckView | null; checking: boolean; changed: string[]; error: string; publishing: boolean
  onJump: (p: DesignProblem) => void; onPublish: (note: string, anyway: boolean) => void; onClose: () => void; onPreview?: () => void
}) {
  const [note, setNote] = useState('')
  const [anyway, setAnyway] = useState(false)
  const errors = check?.problems.filter((p) => p.severity === 'ERROR') || []
  const warnings = check?.problems.filter((p) => p.severity === 'WARNING') || []
  const failing = check?.tests.filter((t) => !t.passed) || []
  const nothing = changed.length === 0
  const canPublish = !!check && check.valid && !nothing && (check.testsPass || anyway) && !checking && !publishing

  let headline: string, tone: string
  if (checking || !check) [headline, tone] = ['Checking the design…', 'quiet']
  else if (!check.valid) [headline, tone] = [`${errors.length} ${errors.length === 1 ? 'problem' : 'problems'} to fix`, 'bad']
  else if (nothing) [headline, tone] = ['No changes yet', 'quiet']
  else if (!check.testsPass) [headline, tone] = [`${failing.length} walk-through${failing.length === 1 ? ' no longer passes' : 's no longer pass'}`, 'warn']
  else [headline, tone] = ['Ready to publish', 'good']

  return (
    <div className="report-scrim" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <aside className="report glass" role="dialog" aria-label="Review and publish">
        <div className="insp-head">
          <div>
            <div className="eyebrow">Review &amp; publish</div>
            <h2 className={'h report-headline ' + tone}>{checking ? <Icon.spinner /> : tone === 'good' ? <Icon.check /> : tone === 'bad' ? <Icon.alert /> : null} {headline}</h2>
          </div>
          <button className="d-icon" onClick={onClose} aria-label="Close"><Icon.x /></button>
        </div>
        <div className="insp-body">
          {error && <div className="callout error"><Icon.alert />{error}</div>}

          {check && check.changes.length > 0 && (
            <section className="r-sec">
              <div className="r-title">What changes</div>
              <ul className="r-changes">
                {check.changes.map((c, i) => (
                  <li key={i}><span className={'status ' + KIND[c.kind][1]}>{KIND[c.kind][0]}</span><span>{c.sentence}</span></li>
                ))}
              </ul>
              {check.advice && <div className="r-advice"><Icon.flag /> {check.advice}</div>}
            </section>
          )}
          {check && check.valid && nothing && <div className="d-hint">Edit the flow, questions or settings and the changes show up here.</div>}
          {check && check.valid && !nothing && check.changes.length === 0 && (
            <div className="d-hint">Only walk-throughs or comments changed: the design itself, and its version, stay the same.</div>
          )}

          {errors.length > 0 && (
            <section className="r-sec">
              <div className="r-title">Must fix</div>
              {errors.map((p, i) => <ProblemRow key={i} p={p} onJump={onJump} />)}
            </section>
          )}

          {check && check.tests.length > 0 && (
            <section className="r-sec">
              <div className="r-title">Saved walk-throughs <span className="mono muted">{check.tests.length - failing.length}/{check.tests.length}</span></div>
              {check.tests.map((t) => (
                <div key={t.file} className={'r-test' + (t.passed ? '' : ' fail')}>
                  {t.passed ? <Icon.check /> : <Icon.x />}
                  <div>
                    <div>{t.name}</div>
                    <div className="mono d-key">{t.file}</div>
                    {!t.passed && t.message && <div className="r-msg">{t.message}</div>}
                  </div>
                </div>
              ))}
            </section>
          )}

          {warnings.length > 0 && (
            <section className="r-sec">
              <div className="r-title">Worth a look</div>
              {warnings.map((p, i) => <ProblemRow key={i} p={p} onJump={onJump} />)}
            </section>
          )}

          {changed.length > 0 && (
            <section className="r-sec">
              <div className="r-title">Files that will change</div>
              <div className="d-chips">{changed.map((f) => <span key={f} className="tag mono" style={{ fontSize: 11.5 }}>{f}</span>)}</div>
            </section>
          )}
        </div>

        <div className="report-foot">
          {check && check.valid && !check.testsPass && !nothing && (
            <label className="toggle" style={{ marginBottom: 12 }}>
              <input type="checkbox" checked={anyway} onChange={(e) => setAnyway(e.target.checked)} />
              <span className="track" />
              <span className="small">Publish anyway. I'll update the walk-throughs that fail.</span>
            </label>
          )}
          <textarea className="input" rows={2} aria-label="What changed and why" placeholder="What changed and why (kept with the backup of the old design)" value={note} onChange={(e) => setNote(e.target.value)} />
          <div className="sheet-actions" style={{ marginTop: 12 }}>
            <span className="d-hint" style={{ marginRight: 'auto', alignSelf: 'center' }}>New cases use it at once; running cases keep their version.</span>
            {onPreview && <button className="btn ghost" onClick={onPreview}><Icon.eye /> Preview the forms</button>}
            <button className="btn primary" disabled={!canPublish} onClick={() => onPublish(note, anyway)}>
              {publishing ? <Icon.spinner /> : <Icon.arrow />} Publish
            </button>
          </div>
        </div>
      </aside>
    </div>
  )
}

function ProblemRow({ p, onJump }: { p: DesignProblem; onJump: (p: DesignProblem) => void }) {
  return (
    <button className={'r-problem ' + (p.severity === 'ERROR' ? 'bad' : 'warn')} onClick={() => onJump(p)}>
      {p.severity === 'ERROR' ? <Icon.alert /> : <Icon.flag />}
      <span>
        <span>{p.message}</span>
        <span className="mono d-key">{p.file}{p.where ? ' · ' + p.where : ''}</span>
      </span>
      <Icon.arrow />
    </button>
  )
}
