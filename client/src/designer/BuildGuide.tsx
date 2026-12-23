import { useState } from 'react'
import { Icon } from '../ui'
import { GuideStep, GuideTarget } from './guide'

// A short checklist above the designer: what every workflow needs, ticked off from the draft itself.
// Clicking a step takes you to where it's done. It folds away once you know your way around.
export default function BuildGuide({ appKey, steps, onGo }: { appKey: string; steps: GuideStep[]; onGo: (t: GuideTarget) => void }) {
  const storeKey = 'wg-guide-folded:' + appKey
  const done = steps.filter((s) => s.done).length
  const [folded, setFolded] = useState(() => localStorage.getItem(storeKey) === '1' || (localStorage.getItem(storeKey) === null && done === steps.length))
  const [picked, setPicked] = useState<string | null>(null)
  const fold = (v: boolean) => { setFolded(v); localStorage.setItem(storeKey, v ? '1' : '0') }
  const next = steps.find((s) => !s.done)
  const shown = steps.find((s) => s.key === picked) || next

  if (folded) {
    return (
      <button className="build-guide-folded" onClick={() => fold(false)} aria-expanded="false">
        <Icon.check /> Build guide · {done} of {steps.length} done{next ? ` · next: ${next.title.toLowerCase()}` : ''} <Icon.down />
      </button>
    )
  }

  return (
    <section className="glass build-guide" aria-labelledby="bg-h">
      <div className="build-guide-head">
        <div>
          <h2 className="h" id="bg-h">Build guide</h2>
          <div className="muted small">{done === steps.length ? 'Every step is done. Change anything, then publish again.' : `${done} of ${steps.length} done. Do them in any order.`}</div>
        </div>
        <button className="btn ghost sm" onClick={() => fold(true)} aria-expanded="true">Fold away <Icon.up /></button>
      </div>
      <ol className="wizard-steps build-guide-steps" aria-label="What a workflow needs">
        {steps.map((s) => (
          <li key={s.key} className={(s.done ? 'done' : '') + (shown?.key === s.key ? ' on' : '')}>
            <button type="button" onClick={() => setPicked(s.key)} aria-current={shown?.key === s.key ? 'step' : undefined}>
              {s.title}<span className="sr-only">{s.done ? ' (done)' : ' (to do)'}</span>
            </button>
          </li>
        ))}
      </ol>
      {shown && (
        <div className="build-guide-now">
          <div>
            <div className="row-title">{shown.done ? <><Icon.check /> {shown.title}</> : shown.title}</div>
            <div className="muted small">{shown.why}</div>
            {shown.detail && <div className={'small build-guide-detail' + (shown.done ? ' ok' : '')}>{shown.detail}</div>}
          </div>
          <button className={'btn sm' + (!shown.done ? ' primary' : '')} onClick={() => onGo(shown.target)}>{shown.action} <Icon.arrow /></button>
        </div>
      )}
    </section>
  )
}
