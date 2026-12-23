import { useState } from 'react'
import YAML from 'yaml'
import { Icon } from '../ui'
import { IconBtn } from './controls'
import { Draft } from './model'

type Update = (fn: (d: Draft) => Draft) => void

const FOLDERS = ['fields', 'question-sets', 'tasks', 'workflows', 'tests']

/** Every file as text, for anything the visual editors don't cover (tests, comments, bulk edits). */
export default function FilesTab({ draft, base, update, focus }: { draft: Draft; base: Draft; update: Update; focus?: string }) {
  const paths = Object.keys(draft).sort((a, b) => order(a) - order(b) || a.localeCompare(b))
  const [sel, setSel] = useState(focus && draft[focus] !== undefined ? focus : paths[0])
  const [newPath, setNewPath] = useState('')
  const text = draft[sel] ?? ''
  let error = ''
  try {
    const doc = YAML.parseDocument(text)
    if (doc.errors.length) error = doc.errors[0].message.split('\n')[0]
  } catch (e) {
    error = (e as Error).message
  }
  const okNew = /^(fields|question-sets|tasks|workflows|tests)\/[a-z0-9][a-z0-9_-]*\.yaml$/.test(newPath) && draft[newPath] === undefined

  return (
    <div className="d-split files">
      <div className="glass d-list-panel">
        <div className="d-list">
          {paths.map((p) => (
            <button key={p} className={'d-list-item file' + (p === sel ? ' on' : '')} onClick={() => setSel(p)}>
              <Icon.code />
              <span className="d-list-text"><span className="mono d-file">{p}</span></span>
              {base[p] === undefined ? <span className="d-mark new">new</span> : base[p] !== draft[p] ? <span className="d-mark">edited</span> : null}
            </button>
          ))}
          {Object.keys(base).filter((p) => draft[p] === undefined).map((p) => (
            <div key={p} className="d-list-item file gone"><Icon.trash /><span className="mono d-file">{p}</span><span className="d-mark bad">removed</span></div>
          ))}
        </div>
        <div className="d-list-foot">
          <input className="input d-input mono" aria-label="New file path" placeholder="tests/my-walkthrough.yaml" value={newPath} onChange={(e) => setNewPath(e.target.value.trim())} />
          <button className="btn sm" disabled={!okNew} onClick={() => { update((d) => ({ ...d, [newPath]: '' })); setSel(newPath); setNewPath('') }} aria-label="Add the file"><Icon.plus /></button>
        </div>
        <div className="d-hint" style={{ padding: '0 14px 14px' }}>New files go in {FOLDERS.join(', ')}.</div>
      </div>
      <div className="glass d-edit-panel code">
        <div className="d-code-head">
          <span className="mono">{sel}</span>
          <span className="d-code-status">{error ? <span className="bad"><Icon.alert /> {error}</span> : <span className="ok"><Icon.check /> Valid YAML</span>}</span>
          {sel && !['app.yaml', 'groups.yaml'].includes(sel) && (
            <IconBtn title="Delete file" danger onClick={() => { update((d) => { const n = { ...d }; delete n[sel]; return n }); setSel(paths.find((p) => p !== sel) || 'app.yaml') }}><Icon.trash /></IconBtn>
          )}
          {base[sel] !== undefined && base[sel] !== draft[sel] && (
            <button className="btn sm ghost" onClick={() => update((d) => ({ ...d, [sel]: base[sel] }))}><Icon.undo /> Revert file</button>
          )}
        </div>
        <textarea className="d-code" aria-label={'Contents of ' + sel} spellCheck={false} value={text} onChange={(e) => update((d) => ({ ...d, [sel]: e.target.value }))}
          onKeyDown={(e) => {
            if (e.key !== 'Tab') return
            e.preventDefault()
            const el = e.currentTarget, s = el.selectionStart
            const v = el.value.slice(0, s) + '  ' + el.value.slice(el.selectionEnd)
            update((d) => ({ ...d, [sel]: v }))
            requestAnimationFrame(() => { el.selectionStart = el.selectionEnd = s + 2 })
          }} />
      </div>
    </div>
  )
}

const order = (p: string) => (p === 'app.yaml' ? 0 : p === 'groups.yaml' ? 1 : 2 + FOLDERS.indexOf(p.split('/')[0]))
