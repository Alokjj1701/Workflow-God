import { Fragment, useLayoutEffect, useRef, useState } from 'react'
import { Icon } from '../ui'
import { Model, WorkflowDef, afterList, groupOf, layout, placementKey } from './model'

const W = 236, H = 116, COL = 96, ROW = 26, PAD = 36, PILL = 74

/** The workflow as a left-to-right graph: Start → steps in columns by what they wait for → Done. */
export default function Flow({ m, w, selected, onSelect, onAdd, problemsByTask }: {
  m: Model; w: WorkflowDef; selected: string | null
  onSelect: (k: string | null) => void; onAdd: (after: string | null) => void
  problemsByTask: Record<string, number>
}) {
  const scroller = useRef<HTMLDivElement>(null)
  const [avail, setAvail] = useState(0)
  useLayoutEffect(() => {
    const el = scroller.current
    if (!el) return
    const ro = new ResizeObserver(() => setAvail(el.clientWidth))
    ro.observe(el)
    return () => ro.disconnect()
  }, [])
  const { columns, ends } = layout(w)
  const tallest = Math.max(1, ...columns.map((c) => c.length))
  const height = Math.max(260, tallest * H + (tallest - 1) * ROW + PAD * 2)
  const cy = height / 2
  const pos = new Map<string, { x: number; y: number }>()
  columns.forEach((col, ci) => {
    const colH = col.length * H + (col.length - 1) * ROW
    col.forEach((k, ri) => pos.set(k, { x: PAD + PILL + COL + ci * (W + COL), y: cy - colH / 2 + ri * (H + ROW) }))
  })
  const endX = PAD + PILL + COL + columns.length * (W + COL)
  const width = endX + PILL + PAD

  const curve = (x1: number, y1: number, x2: number, y2: number) => {
    const dx = Math.max(40, (x2 - x1) / 2)
    return `M${x1},${y1} C${x1 + dx},${y1} ${x2 - dx},${y2} ${x2},${y2}`
  }
  const hot = (a: string | null, b: string | null) => selected !== null && (a === selected || b === selected)

  const edges: { d: string; dashed: boolean; hot: boolean; key: string }[] = []
  for (const s of w.steps) {
    const p = pos.get(s.task)!
    const deps = afterList(s).filter((a) => pos.has(a))
    if (!deps.length) edges.push({ key: 'start-' + s.task, d: curve(PAD + PILL, cy, p.x, p.y + H / 2), dashed: !!s.when, hot: hot(null, s.task) })
    for (const a of deps) {
      const q = pos.get(a)!
      edges.push({ key: a + '-' + s.task, d: curve(q.x + W, q.y + H / 2, p.x, p.y + H / 2), dashed: !!s.when, hot: hot(a, s.task) })
    }
  }
  for (const e of ends) {
    const p = pos.get(e)
    if (p) edges.push({ key: e + '-end', d: curve(p.x + W, p.y + H / 2, endX, cy), dashed: false, hot: hot(e, null) })
  }

  // Fit the graph to its panel, but never so small it can't be read; past that it scrolls.
  const scale = avail ? Math.max(0.68, Math.min(1, avail / width)) : 1

  return (
    <div className="flow-scroll" ref={scroller} onClick={(e) => { if (e.target === e.currentTarget) onSelect(null) }}>
      <div style={{ width: width * scale, height: height * scale, margin: '0 auto' }}>
      <div className="flow" style={{ width, height, transform: `scale(${scale})`, transformOrigin: '0 0' }} onClick={(e) => { if (e.target === e.currentTarget) onSelect(null) }}>
        <svg className="flow-edges" width={width} height={height} aria-hidden="true">
          <defs>
            <linearGradient id="edge-hot" x1="0" x2="1"><stop offset="0" style={{ stopColor: 'var(--aqua)' }} /><stop offset="1" style={{ stopColor: 'var(--lilac)' }} /></linearGradient>
          </defs>
          {edges.map((e) => <path key={e.key} d={e.d} className={'edge' + (e.dashed ? ' dashed' : '') + (e.hot ? ' hot' : '')} />)}
        </svg>

        <div className="flow-pill start" style={{ left: PAD, top: cy - 18 }}><Icon.play /> Start</div>
        <div className="flow-pill end" style={{ left: endX, top: cy - 18 }}><Icon.check /> Done</div>

        {w.steps.map((s) => {
          const p = pos.get(s.task)!
          if (s.isSubflow) {
            const sw = m.workflows[s.task]
            const issues = problemsByTask[s.task] || 0
            return (
              <Fragment key={s.task}>
                <button className={'node subflow' + (selected === s.task ? ' selected' : '') + (sw ? '' : ' missing') + (issues ? ' has-issues' : '')}
                  style={{ left: p.x, top: p.y, width: W, height: H }} onClick={() => onSelect(s.task)}>
                  <div className="node-top">
                    <span className="node-num"><Icon.layers /></span>
                    <span className="node-group">{s.for_each ? 'one per row' : 'sub-case'}</span>
                  </div>
                  <div className="node-title">{sw?.title || s.task}</div>
                  <div className="node-meta">
                    {s.when ? <span className="node-cond" title={'Runs only if ' + s.when}><Icon.branch /> {s.when}</span>
                      : <span title={(sw?.steps.length || 0) + ' steps inside'}><Icon.flow /> {sw?.steps.length || 0} steps</span>}
                    {issues > 0 && <span className="node-issues" title={issues + ' problem(s)'}><Icon.alert /> {issues}</span>}
                  </div>
                </button>
                <button className="node-add" style={{ left: p.x + W - 13, top: p.y + H / 2 - 13 }} title={`Add a step after ${sw?.title || s.task}`}
                  aria-label={`Add a step after ${sw?.title || s.task}`} onClick={() => onAdd(s.task)}><Icon.plus /></button>
              </Fragment>
            )
          }
          const t = m.tasks[s.task]
          const fieldCount = t ? new Set(t.form.flatMap((sec) => [
            ...(sec.include ? (m.questionSets[sec.include]?.fields || []) : []), ...(sec.fields || []),
          ].map(placementKey))).size : 0
          const editable = t ? t.form.some((sec) => !sec.read_only && ((sec.fields?.length ?? 0) > 0 || sec.include)) : false
          const issues = problemsByTask[s.task] || 0
          return (
            <Fragment key={s.task}>
              <button className={'node' + (selected === s.task ? ' selected' : '') + (t ? '' : ' missing') + (issues ? ' has-issues' : '')}
                style={{ left: p.x, top: p.y, width: W, height: H }} onClick={() => onSelect(s.task)}>
                <div className="node-top">
                  <span className="node-num">{t?.number ? String(t.number).padStart(2, '0') : '··'}</span>
                  <span className="node-group">{t ? groupOf(t.assigned_to) : 'missing task'}</span>
                </div>
                <div className="node-title">{t?.title || s.task}</div>
                <div className="node-meta">
                  {s.when
                    ? <span className="node-cond" title={'Runs only if ' + s.when}><Icon.branch /> {s.when}</span>
                    : <>
                      <span title={fieldCount + ' fields'}><Icon.list /> {fieldCount}</span>
                      {!editable && <span title="Every field is read only"><Icon.eye /></span>}
                      {t?.buttons?.return && <span title={'Can send back to ' + t.buttons.return.to.join(', ')}><Icon.undo /></span>}
                      {t?.buttons?.reject && <span title="Can reject the case"><Icon.x /></span>}
                      {t?.attachments?.allowed && <span title="Takes attachments"><Icon.clip /></span>}
                    </>}
                  {issues > 0 && <span className="node-issues" title={issues + ' problem(s)'}><Icon.alert /> {issues}</span>}
                </div>
              </button>
              <button className="node-add" style={{ left: p.x + W - 13, top: p.y + H / 2 - 13 }} title={`Add a step after ${t?.title || s.task}`}
                aria-label={`Add a step after ${t?.title || s.task}`} onClick={() => onAdd(s.task)}><Icon.plus /></button>
            </Fragment>
          )
        })}
        {w.steps.length === 0 && (
          <button className="node empty-node" style={{ left: PAD + PILL + COL, top: cy - H / 2, width: W, height: H }} onClick={() => onAdd(null)}>
            <Icon.plus /> Add the first step
          </button>
        )}
      </div>
      </div>
    </div>
  )
}
