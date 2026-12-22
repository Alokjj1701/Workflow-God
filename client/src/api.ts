// Everything the screens know comes from the server. These types mirror its answers.

export type AppRef = { key: string; name: string; description: string | null; canStart: boolean; category: string | null; paused: boolean; retired: boolean }
export type WorkflowFile = { format: string; key: string; name: string; description: string | null; version: number; exportedAt: string; files: DesignFile[] }
export type SetupStep = { key: string; title: string; why: string; done: boolean; detail: string | null; link: string | null }
export type KeptAnswers = { answers: Record<string, unknown>; savedAt: string }
export type SetupStatus = { workspace: string | null; currency: string; hidden: boolean; done: number; total: number; steps: SetupStep[] }
export type WorkflowSummary = {
  key: string; name: string; description: string | null; category: string | null; ownerId: string | null; owner: string | null; paused: boolean; retired: boolean
  version: number; publishedAt: string | null; publishedBy: string | null; steps: number; whoCanStart: string[]
  running: number; openTasks: number; overdue: number; finishedLast30: number; draftsBy: string[]
}
export type Me = {
  id: string; name: string; email: string | null; groups: string[]; admin: boolean; canStart: boolean; role: 'admin' | 'worker'
  mustChangePassword: boolean; emailNotifications: boolean; test: boolean; apps: AppRef[]; workspace: string | null; welcomed: boolean; currency: string
  away: Away | null
}
export type Away = { startsOn: string; endsOn: string; delegateId: string; delegateName: string; note: string | null; now: boolean }
/** @deprecated kept so older screens compile: the signed-in person. */
export type Person = Me
export type AppInfo = { key: string; name: string; description: string; version: number; fingerprint: string }
export type CaseSummary = {
  id: string; number: number; appKey: string; appName: string; title: string; status: string; startedBy: string
  startedAt: string; updatedAt: string; parentId: string | null; parentNumber: number | null; openTasks: number
}
export type InboxItem = {
  runId: string; caseId: string; caseNumber: number; caseTitle: string; appKey: string; appName: string; taskTitle: string
  taskNumber: number | null; group: string | null; assignee: string | null; claimedBy: string | null; mine: boolean; canClaim: boolean
  openedAt: string; dueAt: string | null; overdue: boolean; reason: string; subCase: boolean
}
export type WorkItem = {
  runId: string; caseId: string; caseNumber: number; caseTitle: string; appKey: string; appName: string; taskKey: string; taskTitle: string
  taskNumber: number | null; group: string | null; holderId: string | null; holder: string | null; openedAt: string; dueAt: string | null
  overdue: boolean; subCase: boolean
}
export type BulkResult = { done: number; skipped: { runId: string; reason: string }[] }
export type Comment = {
  id: number; authorId: string; author: string; runId: string | null; taskTitle: string | null; body: string
  mentions: { id: string; name: string }[]; at: string
}
export type SavedView = { id: number; screen: string; name: string; filters: Record<string, string | number | boolean | null> }
export type ApiToken = {
  id: number; personId: string; person: string; name: string; last4: string; scopes: string[]; createdBy: string
  createdAt: string; expiresAt: string; lastUsedAt: string | null; live: boolean
}
export type Webhook = {
  hook: { id: number; name: string; url: string; events: string[]; appKey: string | null; active: boolean; createdAt: string }
  createdBy: string
  recent: { id: string; event: string; status: string; attempts: number; lastStatus: number | null; lastError: string | null; createdAt: string; sentAt: string | null }[]
}
export type Counts = { mine: number; queue: number; overdue: number; unreadNotifications: number }
export type Step = { key: string; number: number | null; title: string; group: string; status: string | null; kind: 'task' | 'subflow' }
export type FileInfo = { id: string; name: string; size: number; runId: string }
export type Run = {
  id: string; stepKey: string; taskNumber: number; taskTitle: string; group: string | null; assignee: string | null; status: string
  reason: string; openedAt: string; openedNote: string | null; dueAt: string | null; overdue: boolean; claimedBy: string | null
  closedAt: string | null; closedBy: string | null; closedNote: string | null
  canWork: boolean; canEdit: boolean; canClaim: boolean; canRelease: boolean; canAssign: boolean; files: FileInfo[]
}
export type Column = { key: string; label: string; type: string }
export type Answer = { key: string; label: string; display: string; value: unknown; type: string; columns: Column[] }
export type AuditEvent = { at: string; actor: string; summary: string; changes: string[]; note: string | null; hiddenChanges: number }
export type CaseRef = { id: string; number: number; title: string }
export type Child = { id: string; number: number; title: string; status: string; stepKey: string; stepTitle: string; item: number | null; openTasks: number }
export type CaseView = {
  id: string; number: number; appKey: string; appName: string; title: string; status: string; appVersion: number; currentAppVersion: number
  startedBy: string; startedAt: string; steps: Step[]; runs: Run[]; answers: Answer[]; events: AuditEvent[]
  auditTrailIntact: boolean; canReopen: boolean; parent: CaseRef | null; children: Child[]
  upgrade: { toVersion: number; canMove: boolean; reason: string | null } | null
}
export type VersionPlan = {
  version: number; overall: 'SMALL' | 'NEEDS_CARE' | 'BIG'; advice: string; changes: { kind: string; sentence: string }[]
  cases: number; movable: number; blocked: { id: string; number: number; title: string; reason: string }[]
}
export type UpgradePlan = { appKey: string; appName: string; currentVersion: number; versions: VersionPlan[] }
export type Limits = { minLength: number | null; maxLength: number | null; minRows: number | null; maxRows: number | null; maxFiles: number | null; min: number | null; max: number | null }
export type Field = {
  key: string; label: string; type: string; help: string | null; options: string[]; required: boolean; editable: boolean; value: unknown
  columns: Field[]; limits: Limits | null; example: unknown
}
export type Section = { title: string; description: string | null; columns: number; fields: Field[] }
export type FormView = {
  runId: string; caseId: string; caseNumber: number; caseTitle: string; appName: string; status: string; taskNumber: number
  taskTitle: string; taskDescription: string | null; openedNote: string | null; canWork: boolean; editMode: boolean
  assignee: string | null; claimedBy: string | null; canClaim: boolean; canRelease: boolean; dueAt: string | null; overdue: boolean
  sections: Section[]
  buttons: { submit: string; sendBack: { label: string; to: Step[]; commentRequired: boolean } | null; reject: { label: string; reasonRequired: boolean } | null }
  attachments: { allowed: boolean; maxFiles: number; files: FileInfo[]; maxMb: number }
  parent: CaseRef | null
}
export type Notice = { id: number; kind: string; title: string; body: string | null; caseId: string | null; runId: string | null; createdAt: string; readAt: string | null }
export type AdminPerson = {
  id: string; name: string; email: string | null; role: 'admin' | 'worker'; active: boolean; test: boolean; groups: string[]
  mustChangePassword: boolean; locked: boolean; lastLoginAt: string | null; createdAt: string
}
export type GroupInfo = { name: string; apps: string[]; members: number }
export type ImportResult = { created: number; updated: number; unchanged: number; problems: string[]; temporaryPasswords: { person: AdminPerson; temporaryPassword: string }[] }
export type HistoryEntry = {
  at: string; actorId: string | null; actorName: string; action: string; label: string; group: string
  targetId: string | null; targetName: string | null; detail: string | null
}
export type Report = {
  appKey: string; appName: string; at: string
  totals: { running: number; completed: number; rejected: number; startedLast30: number; completedLast30: number; medianDays: number | null; openTasks: number; overdueTasks: number }
  tasks: { taskKey: string; number: number | null; title: string; open: number; overdue: number; oldestDays: number | null; averageHours: number | null }[]
  teams: { team: string; open: number; overdue: number; waiting: number }[]
  weeks: { weekOf: string; started: number; completed: number }[]
}
export type DesignApp = { key: string; name: string; selected: boolean }

export type DesignFile = { path: string; content: string }
export type DesignView = { appName: string; version: number; files: DesignFile[] }
export type DesignProblem = { severity: 'ERROR' | 'WARNING'; file: string | null; where: string | null; message: string }
export type DesignTest = { file: string; name: string; passed: boolean; message: string | null }
export type DesignChange = { kind: 'SMALL' | 'NEEDS_CARE' | 'BIG'; sentence: string }
export type CheckView = {
  valid: boolean; testsPass: boolean; problems: DesignProblem[]; tests: DesignTest[]
  changes: DesignChange[]; overall: DesignChange['kind'] | null; advice: string | null
}
export type PublishView = { version: number; changed: boolean; check: CheckView }
export type DraftView = { baseVersion: number; liveVersion: number; revision: number; files: DesignFile[]; updatedVia: string; updatedAt: string }

export type AssistantStatus = { hasKey: boolean; last4: string | null; keyAddedAt: string | null; model: string; models: string[]; running: boolean }
export type ChatAction = { summary: string; ok: boolean }
export type ChatEntry = { role: 'user' | 'assistant'; text: string; actions: ChatAction[] }
export type ChatView = { transcript: ChatEntry[]; model: string; running: boolean }
export type McpToken = { id: number; name: string; last4: string; createdAt: string; lastUsedAt: string | null }
export type ConnectInfo = { mcpUrl: string; bridgePath: string; bridgeFound: boolean; tokens: McpToken[] }
export type ChatEvent =
  | { type: 'text'; t: string }
  | { type: 'action'; summary: string; ok: boolean; changed: boolean }
  | { type: 'done'; reason: string }
  | { type: 'error'; message: string }

export class ApiError extends Error {
  constructor(message: string, public fieldErrors: Record<string, string> = {}, public status = 0) {
    super(message)
  }
}

/** Called when the server says nobody is signed in (or the sign-in ran out), so the app can show the sign-in screen. */
let onSignedOut: (code: string) => void = () => {}
export const whenSignedOut = (fn: (code: string) => void) => { onSignedOut = fn }

// Every change carries this header. A page on another site can make a browser send our cookie,
// but it can't add a header, so the server can tell real requests from forged ones.
const CSRF = { 'X-WG-Request': '1' }

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { ...CSRF }
  let payload: BodyInit | undefined
  if (body instanceof FormData) payload = body
  else if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }
  let res: Response
  try {
    res = await fetch('/api' + path, { method, headers, body: payload, credentials: 'same-origin' })
  } catch {
    throw new ApiError("Can't reach Workflow God right now. Check your connection, then try again. Nothing you typed is lost.", {}, 0)
  }
  const text = await res.text()
  let data: any = null
  try { data = text ? JSON.parse(text) : null } catch { data = null }
  if (res.status === 401 || data?.code === 'PASSWORD_CHANGE_REQUIRED') onSignedOut(data?.code || 'SIGN_IN')
  if (!res.ok) throw new ApiError(data?.message || plainStatus(res.status), data?.fieldErrors || {}, res.status)
  return data as T
}

/** A plain message for an answer that came back without one (for example from a proxy in between). */
export function plainStatus(status: number): string {
  if (status === 400) return "That request wasn't understood. Reload the page and try again."
  if (status === 401) return 'Please sign in again.'
  if (status === 403) return "You don't have access to that."
  if (status === 404) return "That isn't here any more. It may have been moved or finished."
  if (status === 409) return 'Someone changed this at the same time. Reload the page to see the latest.'
  if (status === 413) return 'That is too big to send. Try a smaller file.'
  if (status === 429) return 'Too many tries in a short time. Wait a minute, then try again.'
  if (status === 502 || status === 503 || status === 504) return 'Workflow God is busy or restarting. Wait a moment, then try again.'
  return `Something went wrong (${status}). Please try again.`
}

const qs = (o: Record<string, unknown>) => {
  const p = Object.entries(o).filter(([, v]) => v !== undefined && v !== null && v !== '').map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`)
  return p.length ? '?' + p.join('&') : ''
}

export const api = {
  login: (login: string, password: string) => call<{ me: Me; token: string }>('POST', '/auth/login', { login, password }),
  logout: () => call<null>('POST', '/auth/logout'),
  logoutAll: () => call<null>('POST', '/auth/logout-all'),
  authOptions: () => call<{ sso: boolean; passwordLogin: boolean; oidc: boolean; oidcLabel: string | null; workspace: string | null }>('GET', '/auth/options'),
  changePassword: (current: string, password: string) => call<Me>('POST', '/auth/password', { current, password }),
  me: () => call<Me>('GET', '/me'),
  setAway: (a: { startsOn: string; endsOn: string; delegate: string; note: string }) => call<Me>('PUT', '/me/away', a),
  cancelAway: () => call<Me>('DELETE', '/me/away'),
  people: (q: string) => call<{ id: string; name: string }[]>('GET', '/people' + qs({ q })),
  welcome: (seen: boolean) => call<Me>('PUT', '/me/welcome', { seen }),
  preferences: (emailNotifications: boolean) => call<Me>('PUT', '/me/preferences', { emailNotifications }),
  app: (key?: string) => call<AppInfo>('GET', '/app' + qs({ key })),
  inbox: (o: { includeTaken?: boolean; app?: string } = {}) => call<InboxItem[]>('GET', '/inbox' + qs(o)),
  counts: () => call<Counts>('GET', '/counts'),
  cases: (o: { app?: string; status?: string; q?: string; children?: boolean; offset?: number; limit?: number } = {}) =>
    call<CaseSummary[]>('GET', '/cases' + qs(o)),
  start: (app: string) => call<CaseView>('POST', '/cases', { app }),
  claim: (runId: string) => call<FormView>('POST', `/runs/${runId}/claim`),
  release: (runId: string) => call<FormView>('POST', `/runs/${runId}/release`),
  assign: (runId: string, to: string, note: string) => call<CaseView>('POST', `/runs/${runId}/assign`, { to, note }),
  uploadTo: (runId: string, field: string, file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return call<FileInfo>('POST', `/runs/${runId}/files?field=${encodeURIComponent(field)}`, fd)
  },
  notifications: (unread = false) => call<Notice[]>('GET', '/notifications' + qs({ unread, limit: 40 })),
  readNotice: (id: number) => call<null>('POST', `/notifications/${id}/read`),
  readAllNotices: () => call<null>('POST', '/notifications/read-all'),
  users: (o: { q?: string; group?: string; role?: string; active?: boolean; test?: boolean; offset?: number; limit?: number }) =>
    call<{ people: AdminPerson[]; total: number }>('GET', '/admin/users' + qs(o)),
  createUser: (p: { id: string; name: string; email?: string; role: string; groups: string[]; password?: string }) =>
    call<{ person: AdminPerson; temporaryPassword: string | null }>('POST', '/admin/users', p),
  updateUser: (id: string, p: { name?: string; email?: string; role?: string; groups?: string[] }) => call<AdminPerson>('PUT', `/admin/users/${id}`, p),
  setUserActive: (id: string, active: boolean) => call<{ person: AdminPerson; backInQueue: number; stillWithThem: number }>('PUT', `/admin/users/${id}/active`, { active }),
  resetPassword: (id: string) => call<{ temporaryPassword: string }>('POST', `/admin/users/${id}/reset-password`),
  importUsers: (file: File, defaultPassword: string, test: boolean) => {
    const fd = new FormData()
    fd.append('file', file)
    if (defaultPassword) fd.append('defaultPassword', defaultPassword)
    fd.append('test', String(test))
    return call<ImportResult>('POST', '/admin/users/import', fd)
  },
  userAway: (id: string) => call<Away | null>('GET', `/admin/users/${encodeURIComponent(id)}/away`),
  setUserAway: (id: string, a: { startsOn: string; endsOn: string; delegate: string; note: string }) => call<Away>('PUT', `/admin/users/${encodeURIComponent(id)}/away`, a),
  cancelUserAway: (id: string) => call<null>('DELETE', `/admin/users/${encodeURIComponent(id)}/away`),
  deleteTestUsers: () => call<{ deleted: number }>('DELETE', '/admin/users/test'),
  groups: () => call<GroupInfo[]>('GET', '/admin/groups'),
  report: (app?: string) => call<Report>('GET', '/admin/reports' + qs({ app })),
  work: (o: { app?: string; task?: string; holder?: string; group?: string; overdue?: boolean; unheld?: boolean; q?: string; offset?: number; limit?: number }) =>
    call<{ items: WorkItem[]; total: number }>('GET', '/admin/work' + qs(o)),
  reassign: (runIds: string[], to: string | null, note: string) => call<BulkResult>('POST', '/admin/work/reassign', { runIds, to, note }),
  webhooks: () => call<{ hooks: Webhook[]; events: string[] }>('GET', '/admin/webhooks'),
  createWebhook: (h: { name: string; url: string; events: string[]; app?: string }) => call<{ hook: Webhook['hook']; secret: string }>('POST', '/admin/webhooks', h),
  setWebhookActive: (id: number, active: boolean) => call<null>('PUT', `/admin/webhooks/${id}/active`, { active }),
  deleteWebhook: (id: number) => call<null>('DELETE', `/admin/webhooks/${id}`),
  testWebhook: (id: number) => call<{ delivery: string }>('POST', `/admin/webhooks/${id}/test`),
  apiTokens: () => call<ApiToken[]>('GET', '/admin/tokens'),
  createApiToken: (t: { person: string; name: string; scopes: string[]; days: number }) => call<{ info: ApiToken; token: string }>('POST', '/admin/tokens', t),
  revokeApiToken: (id: number) => call<null>('DELETE', `/admin/tokens/${id}`),
  history: (o: { group?: string; q?: string; offset?: number; limit?: number }) =>
    call<{ entries: HistoryEntry[]; intact: boolean }>('GET', '/admin/history' + qs(o)),
  designApps: () => call<DesignApp[]>('GET', '/design/apps'),
  designTemplates: () => call<{ key: string; name: string; description: string }[]>('GET', '/design/templates'),
  createDesignApp: (name: string, description: string, template: string, files?: DesignFile[]) => call<DesignApp[]>('POST', '/design/apps', { name, description, template, files }),
  exportWorkflow: (key: string) => call<WorkflowFile>('GET', '/admin/workflows/' + encodeURIComponent(key) + '/export'),
  setup: () => call<SetupStatus>('GET', '/admin/setup'),
  updateSetup: (body: { workspace?: string; currency?: string; hidden?: boolean }) => call<SetupStatus>('PUT', '/admin/setup', body),
  workflows: () => call<{ workflows: WorkflowSummary[] }>('GET', '/admin/workflows').then((r) => r.workflows),
  updateWorkflow: (key: string, body: { category?: string; owner?: string; paused?: boolean; retired?: boolean }) =>
    call<{ workflows: WorkflowSummary[] }>('PUT', '/admin/workflows/' + encodeURIComponent(key), body).then((r) => r.workflows),
  previewDesign: (files: DesignFile[], task: string) => call<unknown>('POST', '/design/preview', { files, task }),
  selectDesignApp: (app: string) => call<DesignApp[]>('PUT', '/design/app', { app }),
  views: (screen: string) => call<SavedView[]>('GET', '/me/views' + qs({ screen })),
  saveView: (screen: string, name: string, filters: SavedView['filters']) => call<SavedView>('PUT', '/me/views', { screen, name, filters }),
  deleteView: (id: number) => call<null>('DELETE', `/me/views/${id}`),
  comments: (caseId: string) => call<Comment[]>('GET', `/cases/${caseId}/comments`),
  comment: (caseId: string, body: string, runId?: string) =>
    call<{ comment: Comment; notTold: { id: string; name: string }[] }>('POST', `/cases/${caseId}/comments`, { body, runId }),
  case: (id: string) => call<CaseView>('GET', `/cases/${id}`),
  reopenPreview: (id: string, step: string, mode: string) => call<Step[]>('POST', `/cases/${id}/reopen/preview`, { step, mode }),
  moveToNewest: (id: string) => call<CaseView>('POST', `/cases/${id}/move-to-newest`),
  upgradePlan: (app: string) => call<UpgradePlan>('GET', `/apps/${encodeURIComponent(app)}/upgrade`),
  moveAll: (app: string, fromVersion: number) => call<{ moved: number; kept: number }>('POST', `/apps/${encodeURIComponent(app)}/upgrade`, { fromVersion }),
  reopen: (id: string, step: string, mode: string, keepAnswers: boolean, reason: string) =>
    call<CaseView>('POST', `/cases/${id}/reopen`, { step, mode, keepAnswers, reason }),
  form: (runId: string, edit = false) => call<FormView>('GET', `/runs/${runId}/form?edit=${edit}`),
  draft: (runId: string, answers: Record<string, unknown>) => call<FormView>('POST', `/runs/${runId}/form`, { answers }),
  /** Answers typed but not sent yet, kept on the server so a long form survives a closed tab. */
  keptAnswers: (runId: string) => call<KeptAnswers | null>('GET', `/runs/${runId}/draft`),
  keepAnswers: (runId: string, answers: Record<string, unknown>) => call<KeptAnswers>('PUT', `/runs/${runId}/draft`, { answers }),
  forgetAnswers: (runId: string) => call<null>('DELETE', `/runs/${runId}/draft`),
  submit: (runId: string, answers: Record<string, unknown>) => call<CaseView>('POST', `/runs/${runId}/submit`, { answers }),
  edit: (runId: string, answers: Record<string, unknown>, reason: string) => call<CaseView>('POST', `/runs/${runId}/edit`, { answers, reason }),
  sendBack: (runId: string, to: string, comment: string) => call<CaseView>('POST', `/runs/${runId}/return`, { to, comment }),
  reject: (runId: string, reason: string) => call<CaseView>('POST', `/runs/${runId}/reject`, { reason }),
  upload: (runId: string, file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return call<FileInfo>('POST', `/runs/${runId}/files`, fd)
  },
  design: () => call<DesignView>('GET', '/design'),
  designDraft: () => call<DraftView | null>('GET', '/design/draft'),
  saveDesignDraft: (baseVersion: number, revision: number, files: DesignFile[]) =>
    call<DraftView>('PUT', '/design/draft', { baseVersion, revision, files }),
  discardDesignDraft: () => call<null>('DELETE', '/design/draft'),
  checkDesign: (files: DesignFile[]) => call<CheckView>('POST', '/design/check', { files }),
  publishDesign: (files: DesignFile[], acceptFailingTests: boolean, note: string) =>
    call<PublishView>('POST', '/design/publish', { files, acceptFailingTests, note }),
  assistantStatus: () => call<AssistantStatus>('GET', '/assistant/status'),
  saveApiKey: (apiKey: string) => call<AssistantStatus>('PUT', '/assistant/key', { apiKey }),
  deleteApiKey: () => call<null>('DELETE', '/assistant/key'),
  connectInfo: () => call<ConnectInfo>('GET', '/connect'),
  createToken: (name: string) => call<{ info: McpToken; token: string }>('POST', '/connect/tokens', { name }),
  revokeToken: (id: number) => call<null>('DELETE', `/connect/tokens/${id}`),
  chatHistory: () => call<ChatView>('GET', '/assistant/chat'),
  clearChat: () => call<null>('DELETE', '/assistant/chat'),
  stopChat: () => call<null>('POST', '/assistant/chat/stop'),
  /** Sends a message; calls onEvent for each server-sent event until the answer ends. */
  sendChat: async (text: string, model: string, onEvent: (e: ChatEvent) => void, signal?: AbortSignal) => {
    const res = await fetch('/api/assistant/chat', {
      method: 'POST',
      headers: { ...CSRF, 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      credentials: 'same-origin',
      body: JSON.stringify({ text, model }),
      signal,
    })
    if (!res.ok || !res.body) {
      const data = await res.json().catch(() => null)
      throw new ApiError(data?.message || plainStatus(res.status), {}, res.status)
    }
    const reader = res.body.getReader()
    const dec = new TextDecoder()
    let buf = ''
    for (;;) {
      const { value, done } = await reader.read()
      if (done) break
      buf += dec.decode(value, { stream: true })
      let i
      while ((i = buf.indexOf('\n\n')) >= 0) {
        const chunk = buf.slice(0, i)
        buf = buf.slice(i + 2)
        let name = 'message'
        let data = ''
        for (const line of chunk.split('\n')) {
          if (line.startsWith('event:')) name = line.slice(6).trim()
          else if (line.startsWith('data:')) data += line.slice(5)
        }
        if (data) onEvent({ type: name, ...JSON.parse(data) } as ChatEvent)
      }
    }
  },
  fileUrl: (id: string) => `/api/files/${id}`,
  caseExportUrl: (id: string) => `/api/admin/cases/${id}/export`,
  casesCsvUrl: (o: { app?: string; status?: string; from?: string; to?: string }) => '/api/admin/export/cases.csv' + qs(o),
  retention: () => call<{ days: number; on: boolean; dueNow: number; oldestFinished: string | null; onHold: number }>('GET', '/admin/retention'),
  caseHold: (id: string) => call<{ onHold: boolean; reason: string | null; by: string | null; at: string | null }>('GET', `/admin/cases/${id}/hold`),
  setCaseHold: (id: string, hold: boolean, reason: string) =>
    call<{ onHold: boolean; reason: string | null; by: string | null; at: string | null }>('PUT', `/admin/cases/${id}/hold`, { hold, reason }),
  runRetention: () => call<{ removed: number }>('POST', '/admin/retention/run'),
}

export const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString() : '')
export const statusWord = (s: string | null) => (s ? s.charAt(0) + s.slice(1).toLowerCase().replace(/_/g, ' ') : '')
