import AssistantPanel, { Spark } from './AssistantPanel'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { YAMLSeq } from 'yaml'
import NewWorkflow from './NewWorkflow'
import { api, ApiError, CheckView, DesignApp, DesignProblem, Me } from '../api'
import { Callout, Icon, Skeleton, haptic, whileLive } from '../ui'
import { Chips, Pills, Row, Select, Switch, Text } from './controls'
import FieldsTab, { NewField } from './FieldsTab'
import FilesTab from './FilesTab'
import Flow from './Flow'
import Report from './Report'
import OlderVersions from './OlderVersions'
import BuildGuide from './BuildGuide'
import FormPreview from './FormPreview'
import { guideSteps } from './guide'
import PeopleTab, { PEOPLE_FILE } from './PeopleTab'
import SettingsTab from './SettingsTab'
import StepInspector from './StepInspector'
import { Draft, Model, afterList, changedFiles, edit, fileName, newFile, parse, put, sameDraft, slug } from './model'
import { askFirst } from '../confirm'

type Tab = 'flow' | 'fields' | 'people' | 'settings' | 'files'
const LEGACY = 'wg-design-draft'

export default function Designer({ me, onPublished }: { me?: Me; onPublished: () => void }) {
  const [apps, setApps] = useState<DesignApp[]>([])
  const [wPick, setWPick] = useState('')
  useEffect(() => { api.designApps().then(setApps).catch(() => {}) }, [])
  const [base, setBase] = useState<Draft | null>(null)
  const [version, setVersion] = useState(0)
  const [draft, setDraft] = useState<Draft | null>(null)
  const [loadError, setLoadError] = useState('')
  const [restored, setRestored] = useState(false)
  const [tab, setTab] = useState<Tab>('flow')
  const [selected, setSelected] = useState<string | null>(null)
  const [check, setCheck] = useState<CheckView | null>(null)
  const [checking, setChecking] = useState(false)
  const [checkError, setCheckError] = useState('')
  const [report, setReport] = useState(false)
  const [chat, setChat] = useState(() => localStorage.getItem('wg-chat-open') === '1')
  useEffect(() => { localStorage.setItem('wg-chat-open', chat ? '1' : '0') }, [chat])
  const [publishing, setPublishing] = useState(false)
  const [toast, setToast] = useState('')
  const [adding, setAdding] = useState<{ after: string | null } | null>(null)
  const [fieldThen, setFieldThen] = useState<((k: string) => void) | null>(null)
  const [focusFile, setFocusFile] = useState<string | undefined>()
  const [confirmDiscard, setConfirmDiscard] = useState(false)
  const [making, setMaking] = useState(false)
  const [previewing, setPreviewing] = useState<string | null>(null)
  const past = useRef<Draft[]>([])
  const future = useRef<Draft[]>([])
  const lastPush = useRef(0)

  // ── load, restore, keep in step with the server ─────────────────────────
  // The draft lives on the server so the designer, the chat and Claude (MCP) share it.
  // `synced` is the last draft the server and this page agree on; `rev` its revision.
  const rev = useRef(0)
  const draftBase = useRef(0)
  const synced = useRef<Draft | null>(null)
  const busy = useRef(false)
  const [staleFrom, setStaleFrom] = useState(0)
  const [via, setVia] = useState('')

  const toDraft = (files: { path: string; content: string }[]) => Object.fromEntries(files.map((f) => [f.path, f.content])) as Draft
  const toFiles = (d: Draft) => Object.entries(d).map(([path, content]) => ({ path, content }))

  const load = useCallback((keepToast = false) => {
    Promise.all([api.design(), api.designDraft()]).then(async ([v, saved]) => {
      const b = toDraft(v.files)
      setBase(b)
      setVersion(v.version)
      let start = b
      rev.current = 0
      draftBase.current = v.version
      synced.current = b
      setStaleFrom(0)
      if (saved) {
        start = toDraft(saved.files)
        rev.current = saved.revision
        draftBase.current = saved.baseVersion
        synced.current = start
        setRestored(!sameDraft(start, b))
        if (saved.baseVersion !== v.version) setStaleFrom(saved.baseVersion)
      } else {
        // a draft kept in this browser before drafts moved to the server
        try {
          const old = JSON.parse(localStorage.getItem(LEGACY) || 'null')
          if (old && old.version === v.version && !sameDraft(old.files, b)) { start = old.files; setRestored(true) }
        } catch { /* ignore */ }
        localStorage.removeItem(LEGACY)
      }
      setDraft(start)
      past.current = []
      future.current = []
      if (!keepToast) setToast('')
    }).catch((e) => setLoadError(e.message))
  }, [])
  useEffect(() => { load() }, [load])

  // Save shortly after each edit. An unchanged draft is removed rather than kept.
  useEffect(() => {
    if (!draft || !base || busy.current) return
    if (synced.current && sameDraft(draft, synced.current)) return
    const t = window.setTimeout(async () => {
      const d = current.current
      if (!d || busy.current) return
      busy.current = true
      try {
        if (sameDraft(d, base)) {
          if (rev.current > 0) await api.discardDesignDraft()
          rev.current = 0
          draftBase.current = version
          setStaleFrom(0)
        } else {
          if (rev.current === 0) draftBase.current = version
          const r = await api.saveDesignDraft(draftBase.current, rev.current, toFiles(d))
          rev.current = r.revision
        }
        synced.current = d
        setVia('')
      } catch (e) {
        if ((e as ApiError).status === 409) await pull(true)
      } finally {
        busy.current = false
      }
    }, 500)
    return () => window.clearTimeout(t)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [draft, base, version])

  // Pick up changes made elsewhere (the chat, Claude through MCP, another tab).
  const pull = useCallback(async (force = false) => {
    const mine = current.current
    if (!base || !mine) return
    if (!force && (busy.current || !synced.current || !sameDraft(mine, synced.current))) return
    const saved = await api.designDraft().catch(() => undefined)
    if (saved === undefined) return
    const theirs = saved ? toDraft(saved.files) : base
    const theirRev = saved ? saved.revision : 0
    if (theirRev === rev.current && !force) return
    rev.current = theirRev
    draftBase.current = saved ? saved.baseVersion : version
    synced.current = theirs
    setStaleFrom(saved && saved.baseVersion !== version ? saved.baseVersion : 0)
    if (!sameDraft(theirs, mine)) {
      past.current.push(mine)
      future.current = []
      current.current = theirs
      setDraft(theirs)
      setVia(saved ? saved.updatedVia : '')
    }
  }, [base, version])
  useEffect(() => {
    const id = window.setInterval(() => { if (document.visibilityState === 'visible') pull() }, 2000)
    return () => window.clearInterval(id)
  }, [pull])

  // ── edits with undo ───────────────────────────────────────────────────────
  // History lives in refs and is changed outside React's state updaters, which may run twice.
  const current = useRef<Draft | null>(null)
  current.current = draft
  const commit = (next: Draft) => { current.current = next; setDraft(next) }
  const update = useCallback((fn: (d: Draft) => Draft) => {
    const d = current.current
    if (!d) return
    const next = fn(d)
    if (next === d || sameDraft(next, d)) return
    const now = Date.now()
    if (now - lastPush.current > 700) { past.current.push(d); if (past.current.length > 100) past.current.shift() }
    lastPush.current = now
    future.current = []
    commit(next)
  }, [])
  const undo = useCallback(() => {
    const p = past.current.pop()
    if (!p || !current.current) return
    future.current.push(current.current)
    lastPush.current = 0
    commit(p)
  }, [])
  const redo = useCallback(() => {
    const n = future.current.pop()
    if (!n || !current.current) return
    past.current.push(current.current)
    lastPush.current = 0
    commit(n)
  }, [])
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { setReport(false); setAdding(null); setFieldThen(null); return }
      const typing = (e.target as HTMLElement).closest('input, textarea, select')
      if (typing || !(e.metaKey || e.ctrlKey) || e.key.toLowerCase() !== 'z') return
      e.preventDefault()
      if (e.shiftKey) redo()
      else undo()
    }
    window.addEventListener('keydown', key)
    return () => window.removeEventListener('keydown', key)
  }, [undo, redo])

  // ── live check ────────────────────────────────────────────────────────────
  const seq = useRef(0)
  useEffect(() => {
    if (!draft) return
    const n = ++seq.current
    setChecking(true)
    const live = { current: true }
    const t = window.setTimeout(() => {
      api.checkDesign(Object.entries(draft).map(([path, content]) => ({ path, content })))
        .then(whileLive(live, (c) => { if (n === seq.current) { setCheck(c); setCheckError('') } }))
        .catch(whileLive(live, (e) => { if (n === seq.current) setCheckError(e.message) }))
        .finally(() => { if (n === seq.current) setChecking(false) })
    }, 650)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [draft])

  const m: Model | null = useMemo(() => (draft ? parse(draft) : null), [draft])
  const changed = useMemo(() => (draft && base ? changedFiles(base, draft) : []), [draft, base])

  if (loadError) return <Callout kind="error">{loadError}</Callout>
  if (!draft || !base || !m) return <div className="glass card"><Skeleton title rows={3} /></div>
  if (me && !me.admin) return <Callout kind="error">Only admins can change the design.</Callout>

  const w = m.workflows[wPick] || (m.app && m.workflows[m.app.start]) || Object.values(m.workflows)[0]
  const workflowList = Object.values(m.workflows)
  const switchApp = async (key: string) => {
    if (changed.length && !(await askFirst({ title: 'Switch to another workflow?', body: 'Your unpublished changes here stay saved as a draft, ready when you come back.', action: 'Switch' }))) return
    try {
      await api.selectDesignApp(key)
      window.location.reload()
    } catch (e) {
      setToast((e as Error).message)
    }
  }
  const previewSteps = (w?.steps || []).filter((st) => !st.isSubflow && m.tasks[st.task]).map((st) => ({ key: st.task, title: m.tasks[st.task].title }))
  const errors = check?.problems.filter((p) => p.severity === 'ERROR').length ?? 0
  const failing = check?.tests.filter((t) => !t.passed).length ?? 0

  const taskOfFile = (file: string | null) => Object.values(m.tasks).find((t) => t.file === file)?.key
  const problemsByTask: Record<string, number> = {}
  for (const p of check?.problems || []) {
    if (p.severity !== 'ERROR') continue
    const k = taskOfFile(p.file) || (p.file?.startsWith('workflows/') ? p.where?.match(/^steps\.([a-z0-9_]+)/)?.[1] : undefined)
    if (k) problemsByTask[k] = (problemsByTask[k] || 0) + 1
  }

  const jump = (p: DesignProblem) => {
    setReport(false)
    const k = taskOfFile(p.file) || (p.file?.startsWith('workflows/') ? p.where?.match(/^steps\.([a-z0-9_]+)/)?.[1] : undefined)
    if (k && m.tasks[k]) { setTab('flow'); setSelected(k); return }
    if (p.file === PEOPLE_FILE) { setTab('people'); return }
    if (p.file === 'app.yaml' || p.file === 'groups.yaml') { setTab('settings'); return }
    if (p.file?.startsWith('fields/')) { setTab('fields'); return }
    setFocusFile(p.file || undefined)
    setTab('files')
  }

  const publish = async (note: string, anyway: boolean) => {
    setPublishing(true)
    try {
      const r = await api.publishDesign(Object.entries(draft).map(([path, content]) => ({ path, content })), anyway, note)
      haptic('success')
      rev.current = 0
      synced.current = null
      setReport(false)
      setRestored(false)
      setVia('')
      setToast(r.changed ? (r.version !== version ? `Published as version ${r.version}. New cases use it from now on.` : 'Saved. The design itself didn’t change, so the version stays the same.') : 'Nothing to publish.')
      load(true)
      onPublished()
    } catch (e) {
      haptic('warn')
      setCheckError((e as ApiError).message)
    } finally {
      setPublishing(false)
    }
  }

  const discard = () => {
    if (!confirmDiscard) {
      setConfirmDiscard(true)
      window.setTimeout(() => setConfirmDiscard(false), 3500)
      return
    }
    setConfirmDiscard(false)
    update(() => base)
    setRestored(false)
    setSelected(null)
  }

  let status
  if (m.broken.length) status = <span className="status bad">{m.broken.length} file{m.broken.length > 1 ? 's' : ''} can't be read</span>
  else if (checking && !check) status = <span className="status quiet">Checking…</span>
  else if (checkError) status = <span className="status bad">Check failed</span>
  else if (errors) status = <span className="status bad">{errors} problem{errors > 1 ? 's' : ''}</span>
  else if (failing) status = <span className="status warn">{failing} walk-through{failing > 1 ? 's' : ''} failing</span>
  else status = <span className="status good">Valid · {check?.tests.length ?? 0} walk-throughs pass</span>

  return (
    <div className={'designer-wrap' + (chat ? ' with-chat' : '')}>
    <div className="designer enter">
      <div className="d-header">
        <div>
          <a className="crumb" href="#/"><Icon.back /> My work</a>
          <div className="eyebrow" style={{ margin: '16px 0 8px' }}>Designer · live version v{version}</div>
          <h1 className="title">Design <em className="d-em">{m.app?.name || 'the app'}</em></h1>
          <div className="d-app-pick">
            {apps.length > 1 && <>
              <span className="muted small">Workflow</span>
              <select className="input sm" value={apps.find((a) => a.selected)?.key || ''} onChange={(e) => switchApp(e.target.value)} aria-label="Workflow to design">
                {apps.map((a) => <option key={a.key} value={a.key}>{a.name}</option>)}
              </select>
            </>}
            <button className="btn ghost sm" onClick={() => setMaking(true)}><Icon.plus /> New workflow</button>
          </div>
          {making && <NewWorkflow onClose={() => setMaking(false)} onDone={() => window.location.reload()} />}
          <div className="d-status">
            {status}
            <span className="d-changes">{changed.length ? `${changed.length} file${changed.length > 1 ? 's' : ''} changed` : 'No unpublished changes'}</span>
            {checking && check && <Icon.spinner />}
          </div>
        </div>
        <div className="d-actions">
          <button className="d-icon" title="Undo (⌘Z)" aria-label="Undo" disabled={!past.current.length} onClick={undo}><Icon.undo /></button>
          <button className="d-icon flip" title="Redo (⇧⌘Z)" aria-label="Redo" disabled={!future.current.length} onClick={redo}><Icon.undo /></button>
          <button className={'btn ' + (confirmDiscard ? 'danger' : 'ghost')} disabled={!changed.length} onClick={discard}>{confirmDiscard ? 'Discard all changes?' : 'Discard'}</button>
          <button className={'btn ask' + (chat ? ' on' : '')} onClick={() => setChat((v) => !v)} aria-pressed={chat}><Spark /> Ask Claude</button>
          <button className="btn primary" onClick={() => setReport(true)}>Review &amp; publish <Icon.arrow /></button>
        </div>
      </div>

      {(toast || restored || staleFrom > 0 || via) && (
        <div className="callouts" style={{ margin: '0 0 18px' }}>
          {toast && <div className="callout"><Icon.check /> {toast}</div>}
          {staleFrom > 0 && (
            <div className="callout error"><Icon.flag /> Your draft started from version {staleFrom}, but version {version} has been published since. Publishing it would undo those changes. Look at the review first, or discard your draft.</div>
          )}
          {via && via !== 'designer' && (
            <div className="callout info"><Icon.flag /> {via === 'chat' ? 'Claude changed your draft from the chat.' : via === 'mcp' ? 'Claude changed your draft from Claude Desktop or Claude Code.' : 'Your draft changed in another window.'} Undo puts it back.</div>
          )}
          {restored && !staleFrom && <div className="callout note"><Icon.flag /> Picked up your unpublished draft from last time.</div>}
        </div>
      )}

      {apps.find((a) => a.selected) && <OlderVersions appKey={apps.find((a) => a.selected)!.key} bump={version} />}

      {apps.find((a) => a.selected) && m.app && (
        <BuildGuide appKey={apps.find((a) => a.selected)!.key}
          steps={guideSteps(m, m.workflows[m.app.start], { errors, failing, checked: !!check && !checkError }, changed.length)}
          onGo={(t) => {
            if (t === 'review') { setReport(true); return }
            setTab(t.tab); setFocusFile(undefined)
            if (t.select) { setWPick(m.app?.start || ''); setSelected(t.select) }
            else if (t.tab === 'flow' && m.workflows[m.app?.start || '']?.steps.length === 0) setAdding({ after: null })
          }} />
      )}

      <div className="d-tabs">
        <Pills value={tab} onChange={(t) => { setTab(t); setFocusFile(undefined) }} options={[['flow', 'Flow'], ['fields', 'Questions'], ['people', 'People'], ['settings', 'App & teams'], ['files', 'Files']]} />
      </div>

      {tab === 'flow' && (w ? (
        <div className={'d-flow-wrap' + (selected ? ' with-inspector' : '')}>
          <div className="glass d-canvas">
            <div className="d-canvas-head">
              {workflowList.length > 1 ? (
                <select className="input sm d-wf-pick" value={w.key} onChange={(e) => { setWPick(e.target.value); setSelected(null) }} aria-label="Workflow">
                  {workflowList.map((x) => <option key={x.key} value={x.key}>{x.key === m.app?.start ? 'Main · ' : 'Sub-cases · '}{x.title || x.key} ({x.steps.length})</option>)}
                </select>
              ) : <span className="eyebrow">Workflow · {w.title || w.key}</span>}
              <span className="d-legend"><i className="solid" /> runs <i className="dashed" /> only if</span>
              <button className="btn sm" onClick={() => setAdding({ after: selected })}><Icon.plus /> Add step</button>
            </div>
            <Flow m={m} w={w} selected={selected} onSelect={setSelected} onAdd={(after) => setAdding({ after })} problemsByTask={problemsByTask} />
          </div>
          {selected && w.steps.some((s) => s.task === selected) && (
            <StepInspector m={m} w={w} stepKey={selected} update={update} onClose={() => setSelected(null)}
              onNewField={(then) => setFieldThen(() => then)} onPreview={() => setPreviewing(selected)} />
          )}
        </div>
      ) : <Callout kind="error">The app has no workflow file. Add one in Files.</Callout>)}
      {tab === 'fields' && <FieldsTab m={m} draft={draft} update={update} />}
      {tab === 'people' && <PeopleTab m={m} draft={draft} me={me?.id || ''} update={update} />}
      {tab === 'settings' && <SettingsTab m={m} update={update} />}
      {tab === 'files' && <FilesTab key={focusFile} draft={draft} base={base} update={update} focus={focusFile} />}

      {adding && w && <AddStep m={m} wKey={w.key} after={adding.after} update={update} onClose={() => setAdding(null)} onCreated={(k) => { setAdding(null); setSelected(k); setTab('flow') }} />}
      {fieldThen && (
        <div className="report-scrim" onClick={(e) => { if (e.target === e.currentTarget) setFieldThen(null) }}>
          <div className="glass modal">
            <NewField m={m} draft={draft} update={update} onCancel={() => setFieldThen(null)}
              onCreated={(k) => { const then = fieldThen; setFieldThen(null); setTimeout(() => then(k), 0) }} />
          </div>
        </div>
      )}
      {report && <Report check={check} checking={checking} changed={changed} error={checkError} publishing={publishing}
        onJump={jump} onPublish={publish} onClose={() => setReport(false)}
        onPreview={previewSteps.length ? () => { setReport(false); setPreviewing(previewSteps[0].key) } : undefined} />}
      {previewing && <FormPreview draft={draft} steps={previewSteps} first={previewing} onClose={() => setPreviewing(null)} />}
    </div>
    {chat && <AssistantPanel onClose={() => setChat(false)} onDraftChanged={() => { pull() }} onReview={() => setReport(true)} />}
    </div>
  )
}

function AddStep({ m, wKey, after, update, onClose, onCreated }: {
  m: Model; wKey: string; after: string | null; update: (fn: (d: Draft) => Draft) => void; onClose: () => void; onCreated: (k: string) => void
}) {
  const w = m.workflows[wKey]
  const groups = Object.keys(m.groups)
  const [title, setTitle] = useState('')
  const [group, setGroup] = useState(after && m.tasks[after] ? m.tasks[after].assigned_to.replace('group:', '') : groups[0])
  const [deps, setDeps] = useState<string[]>(after ? [after] : w.steps.length ? [w.steps[w.steps.length - 1].task] : [])
  const dependents = after ? w.steps.filter((s) => afterList(s).includes(after)) : []
  const [between, setBetween] = useState(dependents.length > 0)
  const [copyDetails, setCopyDetails] = useState(true)
  const firstSet = Object.keys(m.questionSets)[0]

  const create = () => {
    const key = slug(title, new Set([...Object.keys(m.tasks), ...Object.values(m.tasks).map((t) => t.file.replace(/^tasks\/|\.yaml$/g, '').replace(/-/g, '_'))]))
    const number = Math.max(0, ...Object.values(m.tasks).map((t) => t.number || 0)) + 1
    const form: unknown[] = []
    if (copyDetails && firstSet) form.push({ section: m.questionSets[firstSet].label || 'Details', include: firstSet, read_only: true })
    form.push({ section: 'Your answers', fields: [] })
    update((d) => {
      let next = newFile(d, 'tasks/' + fileName(key), {
        key, number, title: title.trim(), assigned_to: 'group:' + group, form, buttons: { submit: { label: 'Submit' } },
      })
      next = edit(next, w.file, (doc) => {
        if (between && after) {
          w.steps.forEach((s, i) => {
            if (!afterList(s).includes(after)) return
            const joined = [...new Set(afterList(s).map((a) => (a === after ? key : a)))]
            put(doc, ['steps', i, 'after'], joined.length === 1 ? joined[0] : joined)
          })
        }
        const step: Record<string, unknown> = { task: key }
        if (deps.length) step.after = deps.length === 1 ? deps[0] : deps
        // Insert just after the last step it waits for, so the file reads in flow order.
        const at = deps.length ? Math.max(...deps.map((k) => w.steps.findIndex((x) => x.task === k))) + 1 : w.steps.length
        const seq = doc.getIn(['steps']) as YAMLSeq
        seq.items.splice(at, 0, doc.createNode(step))
      })
      return next
    })
    haptic('success')
    onCreated(key)
  }

  return (
    <div className="report-scrim" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div className="glass modal d-pad">
        <div className="eyebrow">New step</div>
        <h2 className="h" style={{ margin: '8px 0 18px' }}>{title || 'Untitled step'}</h2>
        <Row label="Title"><Text value={title} placeholder="e.g. Finance review" onChange={setTitle} /></Row>
        <Row label="Done by"><Select value={group} options={groups} onChange={setGroup} /></Row>
        <Row label="Starts after" hint={deps.length ? undefined : 'Opens as soon as a case starts.'}>
          <Chips value={deps} options={w.steps.map((s) => ({ key: s.task, label: m.tasks[s.task]?.title || s.task }))} onChange={setDeps} />
        </Row>
        {dependents.length > 0 && (
          <Switch checked={between} onChange={setBetween}
            label={<>Put it before {dependents.map((s) => m.tasks[s.task]?.title || s.task).join(' and ')} <span className="muted small">(they wait for this step instead)</span></>} />
        )}
        {firstSet && <Switch checked={copyDetails} onChange={setCopyDetails} label={<>Show “{m.questionSets[firstSet].label || firstSet}” read only</>} />}
        <div className="sheet-actions" style={{ marginTop: 20 }}>
          <button className="btn ghost" onClick={onClose}>Cancel</button>
          <button className="btn primary" disabled={!title.trim() || !group} onClick={create}><Icon.plus /> Add step</button>
        </div>
      </div>
    </div>
  )
}
