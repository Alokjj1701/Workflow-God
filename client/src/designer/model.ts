// The designer edits the app's YAML files directly. A draft is just { path: text }. The model
// below is read from the draft for drawing; every edit parses the one file it touches, changes
// it in place (comments and layout survive) and writes the text back.
import YAML from 'yaml'

export type Draft = Record<string, string>

export const FIELD_TYPES = ['text', 'long_text', 'number', 'money', 'date', 'choice', 'multi_choice', 'yes_no', 'file', 'table'] as const
export const TYPE_LABEL: Record<string, string> = {
  text: 'Short text', long_text: 'Long text', number: 'Number', money: 'Money', date: 'Date', choice: 'Choice',
  multi_choice: 'Several choices', yes_no: 'Yes / No', file: 'File upload', table: 'Table (rows of answers)',
}

export type Rules = { required?: boolean; min?: number; max?: number; min_length?: number; max_length?: number; pattern?: string }
export type FieldDef = { key: string; file: string; label: string; type: string; help?: string; options?: string[]; retired?: boolean; rules?: Rules; columns?: string[]; result_columns?: string[] }
export type Placement = { field: string; required?: boolean; required_when?: string; visible_when?: string; read_only?: boolean; visible_to?: string[] }
export type Section = { section: string; include?: string; fields?: (string | Placement)[]; read_only?: boolean; visible_to?: string[]; visible_when?: string }
export type Buttons = {
  submit?: { label?: string }
  return?: { label?: string; to: string[]; comment?: 'required' | 'optional' }
  reject?: { label?: string; reason?: 'required' | 'optional' }
}
export type TaskDef = {
  key: string; file: string; number?: number; title: string; description?: string; assigned_to: string
  form: Section[]; buttons?: Buttons; attachments?: { allowed?: boolean; max_files?: number }
}
/** A step runs a task, or a sub-workflow (`subflow:`) as sub-cases. For drawing, `task` holds the step's key either way. */
export type Step = { task: string; after?: string | string[]; when?: string; subflow?: string; for_each?: string; on_child_reject?: string; isSubflow?: boolean }
export type WorkflowDef = { key: string; file: string; title?: string; steps: Step[] }
export type QuestionSet = { key: string; file: string; label?: string; fields: (string | Placement)[] }
export type WorkingHoursDef = { time_zone?: string; days?: string[]; from?: string; to?: string; holidays?: (string | Date)[] }
export type AppDef = { key: string; name: string; description?: string; start: string; case_title?: string; who_can_start?: string[]; admins?: string[]; working_hours?: WorkingHoursDef }

export type Model = {
  app: AppDef | null
  groups: Record<string, { description?: string }>
  fields: Record<string, FieldDef>
  questionSets: Record<string, QuestionSet>
  tasks: Record<string, TaskDef>
  workflows: Record<string, WorkflowDef>
  broken: { path: string; message: string }[]
}

/** Lists the format writes inline, like `after: [a, b]`. Everything else stays a block list. */
const FLOW_KEYS = new Set(['after', 'to', 'visible_to', 'who_can_start', 'admins', 'options', 'days', 'holidays'])

const STRINGIFY = { flowCollectionPadding: false, lineWidth: 0 } as const

export function parse(draft: Draft): Model {
  const m: Model = { app: null, groups: {}, fields: {}, questionSets: {}, tasks: {}, workflows: {}, broken: [] }
  for (const [path, text] of Object.entries(draft)) {
    let js: any
    try {
      const doc = YAML.parseDocument(text)
      if (doc.errors.length) throw doc.errors[0]
      js = doc.toJS() ?? {}
    } catch (e) {
      m.broken.push({ path, message: (e as Error).message.split('\n')[0] })
      continue
    }
    if (path === 'app.yaml') m.app = js
    else if (path === 'groups.yaml') m.groups = js || {}
    else if (path.startsWith('fields/')) for (const [k, v] of Object.entries<any>(js)) m.fields[k] = { ...v, key: k, file: path }
    else if (path.startsWith('question-sets/')) for (const [k, v] of Object.entries<any>(js)) m.questionSets[k] = { ...v, key: k, file: path }
    else if (path.startsWith('tasks/') && js.key) m.tasks[js.key] = { form: [], ...js, file: path }
    else if (path.startsWith('workflows/') && js.key) {
      const steps = (Array.isArray(js.steps) ? js.steps : []).map((st: any) =>
        st && st.subflow && !st.task ? { ...st, task: st.subflow, isSubflow: true } : st)
      m.workflows[js.key] = { ...js, steps, file: path }
    }
  }
  return m
}

// ── Editing ──────────────────────────────────────────────────────────────────

type Path = (string | number)[]
const empty = (v: unknown) => v === undefined || v === null || v === '' || (Array.isArray(v) && v.length === 0)

/** Change one file. Empty values remove the key, so files stay as short as the format allows. */
export function edit(draft: Draft, file: string, fn: (doc: YAML.Document) => void): Draft {
  const doc = YAML.parseDocument(draft[file] ?? '{}')
  fn(doc)
  return { ...draft, [file]: doc.toString(STRINGIFY) }
}

export function put(doc: YAML.Document, path: Path, value: unknown) {
  if (empty(value)) {
    if (doc.hasIn(path)) doc.deleteIn(path)
    return
  }
  if (typeof value === 'object') {
    const flow = FLOW_KEYS.has(String(path[path.length - 1])) && Array.isArray(value)
      && value.every((x) => typeof x === 'string') && JSON.stringify(value).length < 70
    doc.setIn(path, doc.createNode(value, { flow }))
  } else doc.setIn(path, value)
}

export const set = (draft: Draft, file: string, path: Path, value: unknown) => edit(draft, file, (d) => put(d, path, value))

export function newFile(draft: Draft, path: string, value: unknown, comment?: string): Draft {
  const doc = new YAML.Document(value)
  if (comment) doc.commentBefore = ' ' + comment
  return { ...draft, [path]: doc.toString(STRINGIFY) }
}

export function removeFile(draft: Draft, path: string): Draft {
  const next = { ...draft }
  delete next[path]
  return next
}

// ── Helpers ──────────────────────────────────────────────────────────────────

export const afterList = (s: Step) => (s.after === undefined ? [] : Array.isArray(s.after) ? s.after : [s.after])
export const placementKey = (p: string | Placement) => (typeof p === 'string' ? p : p.field)
export const groupOf = (assigned: string) => (assigned === 'starter' ? 'Whoever started the case' : assigned?.replace(/^group:/, '') ?? '')

export function slug(title: string, taken: Set<string>) {
  const base = title.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '').replace(/^(\d)/, 'n_$1') || 'step'
  let k = base
  for (let i = 2; taken.has(k); i++) k = `${base}_${i}`
  return k
}
export const fileName = (key: string) => key.replace(/_/g, '-') + '.yaml'

/** Steps laid out in columns: a step sits one column right of the latest step it waits for. */
export function layout(w: WorkflowDef) {
  const byKey = new Map(w.steps.map((s) => [s.task, s]))
  const level = new Map<string, number>()
  const visit = (k: string, seen: Set<string>): number => {
    if (level.has(k)) return level.get(k)!
    if (seen.has(k)) return 0
    seen.add(k)
    const s = byKey.get(k)
    const deps = s ? afterList(s).filter((a) => byKey.has(a)) : []
    const l = deps.length ? Math.max(...deps.map((d) => visit(d, seen))) + 1 : 0
    level.set(k, l)
    return l
  }
  w.steps.forEach((s) => visit(s.task, new Set()))
  const columns: string[][] = []
  w.steps.forEach((s) => (columns[level.get(s.task)!] ||= []).push(s.task))
  const hasDependents = new Set(w.steps.flatMap((s) => afterList(s)))
  const ends = w.steps.filter((s) => !hasDependents.has(s.task)).map((s) => s.task)
  return { columns: columns.map((c) => c || []), level, ends }
}

/** Every step that must finish before this one: the only places a case can be sent back to. */
export function ancestors(w: WorkflowDef, key: string): string[] {
  const byKey = new Map(w.steps.map((s) => [s.task, s]))
  const out = new Set<string>()
  const walk = (k: string) => {
    const s = byKey.get(k)
    if (!s) return
    for (const a of afterList(s)) if (!out.has(a)) { out.add(a); walk(a) }
  }
  walk(key)
  return w.steps.map((s) => s.task).filter((k) => out.has(k))
}

/** Steps that wait (directly or not) on this one, so they can't be picked as its predecessors. */
export function descendants(w: WorkflowDef, key: string): Set<string> {
  const out = new Set<string>()
  let grew = true
  while (grew) {
    grew = false
    for (const s of w.steps) {
      if (out.has(s.task)) continue
      if (afterList(s).some((a) => a === key || out.has(a))) { out.add(s.task); grew = true }
    }
  }
  return out
}

/** How many forms each field appears on (directly or through a question set). */
export function usage(m: Model): Record<string, string[]> {
  const out: Record<string, string[]> = {}
  for (const t of Object.values(m.tasks)) {
    for (const s of t.form || []) {
      const keys = [...(s.include ? (m.questionSets[s.include]?.fields || []) : []), ...(s.fields || [])].map(placementKey)
      for (const k of keys) (out[k] ||= []).includes(t.title) || out[k].push(t.title)
    }
  }
  return out
}

export const sameDraft = (a: Draft, b: Draft) => {
  const ka = Object.keys(a), kb = Object.keys(b)
  return ka.length === kb.length && ka.every((k) => a[k] === b[k])
}
export const changedFiles = (base: Draft, d: Draft) =>
  [...new Set([...Object.keys(base), ...Object.keys(d)])].filter((k) => base[k] !== d[k]).sort()
