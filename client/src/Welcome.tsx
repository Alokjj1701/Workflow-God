import { useState } from 'react'
import { api, Me } from './api'
import { Icon, haptic } from './ui'

type Slide = { icon: JSX.Element; title: string; body: string[] }

// A short tour the first time someone signs in: what's where, in plain words. It shows once;
// "Show the tour again" in the account menu brings it back.
export default function Welcome({ me, onDone }: { me: Me; onDone: (m: Me) => void }) {
  const place = me.workspace || 'Workflow God'
  const first = me.name.split(' ')[0]
  const slides: Slide[] = me.admin ? [
    { icon: <Icon.flow />, title: `Welcome, ${first}`, body: [
      `You look after ${place}: the people, the teams and the workflows they follow.`,
      'Everyone else sees only their own tasks, so what you set up here is what they get.'] },
    { icon: <Icon.check />, title: 'Set it up, step by step', body: [
      'Your home screen has a set-up checklist: name the workspace, add your details, add people and teams, make a workflow, try it, and invite everyone.',
      'Each step ticks itself off when it’s done, and you can do them in any order.'] },
    { icon: <Icon.layers />, title: 'Build and run workflows', body: [
      'Workflows lists everything people can start. Make a new one from scratch or from a copy, and the designer guides you step by step.',
      'Preview each form as people will see it, then publish. Nothing changes for anyone until you do.'] },
    { icon: <Icon.users />, title: 'Keep work moving', body: [
      'People is where you add people and put them in teams. Open work lets you move tasks when someone is away or a team is behind.',
      'Reports show how long things take, and History records who changed what.'] },
  ] : [
    { icon: <Icon.flow />, title: `Welcome, ${first}`, body: [
      `${place} is where you’ll find the work that needs you.`,
      'Here’s a quick look at how it works. It takes about half a minute.'] },
    { icon: <Icon.list />, title: 'Your work, in one place', body: [
      'Yours shows tasks given to you. Team queues shows tasks for any of your teams: take one and it becomes yours.',
      'Anything overdue is marked, and the bell at the top tells you when something new arrives.'] },
    { icon: <Icon.check />, title: 'Doing a task', body: [
      'Open a task, answer the questions, and press the button at the bottom to pass it on.',
      'On some steps, if something isn’t right, you can send it back with a note. Every answer is recorded on the case.'] },
    { icon: <Icon.clock />, title: me.canStart ? 'Starting something, and time away' : 'Time away', body: [
      ...(me.canStart ? ['Start something new from the tiles at the top of your home screen.'] : []),
      'Going on leave? Set out of office from your name at the top right, and your tasks go to whoever covers for you.'] },
  ]
  const [at, setAt] = useState(0)
  const [busy, setBusy] = useState(false)
  const last = at === slides.length - 1
  const s = slides[at]

  const finish = async (then?: string) => {
    setBusy(true)
    try {
      const m = await api.welcome(true)
      haptic('success')
      onDone(m)
    } catch {
      onDone({ ...me, welcomed: true })
    }
    if (then) window.location.hash = then
  }

  return (
    <div className="report-scrim welcome-scrim" onKeyDown={(e) => { if (e.key === 'Escape') finish() }}>
      <section className="modal glass d-pad welcome" role="dialog" aria-modal="true" aria-labelledby="wc-h" aria-describedby="wc-b">
        <div className="welcome-art" aria-hidden="true"><span className="icon-well">{s.icon}</span></div>
        <div className="muted small">{at + 1} of {slides.length}</div>
        <h2 className="h" id="wc-h">{s.title}</h2>
        <div id="wc-b" className="welcome-body">{s.body.map((p, i) => <p key={i}>{p}</p>)}</div>
        <div className="welcome-dots" aria-hidden="true">{slides.map((_, i) => <i key={i} className={i === at ? 'on' : ''} />)}</div>
        <div className="sheet-actions">
          {at === 0
            ? <button className="btn ghost" disabled={busy} onClick={() => finish()}>Skip the tour</button>
            : <button className="btn ghost" onClick={() => setAt(at - 1)}><Icon.back /> Back</button>}
          {!last
            ? <button className="btn primary" autoFocus onClick={() => setAt(at + 1)}>Next <Icon.arrow /></button>
            : me.admin
              ? <button className="btn primary" disabled={busy} onClick={() => finish('#/admin/setup')}>{busy ? <Icon.spinner /> : <Icon.check />} Start set-up</button>
              : <button className="btn primary" disabled={busy} onClick={() => finish('#/')}>{busy ? <Icon.spinner /> : <Icon.check />} Go to my work</button>}
        </div>
      </section>
    </div>
  )
}
