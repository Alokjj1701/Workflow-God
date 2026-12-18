// Everything the screens know comes from the server. These types mirror its answers.

export type Person = { id: string; name: string; groups: string[]; admin: boolean; canStart: boolean }
export type AppInfo = { name: string; description: string; version: number; fingerprint: string }
export type CaseSummary = { id: string; number: number; title: string; status: string; startedBy: string; startedAt: string; updatedAt: string }
export type InboxItem = { runId: string; caseId: string; caseNumber: number; caseTitle: string; taskTitle: string; taskNumber: number; group: string; openedAt: string }
export type Step = { key: string; number: number; title: string; group: string; status: string | null }
export type FileInfo = { id: string; name: string; size: number; runId: string }
export type Run = {
  id: string; stepKey: string; taskNumber: number; taskTitle: string; group: string; status: string
  openedAt: string; openedNote: string | null; closedAt: string | null; closedBy: string | null; closedNote: string | null
  canWork: boolean; canEdit: boolean; files: FileInfo[]
}
export type Answer = { key: string; label: string; display: string; value: unknown }
export type AuditEvent = { at: string; actor: string; summary: string; changes: string[]; note: string | null; hiddenChanges: number }
export type CaseView = {
  id: string; number: number; title: string; status: string; appVersion: number; currentAppVersion: number
  startedBy: string; startedAt: string; steps: Step[]; runs: Run[]; answers: Answer[]; events: AuditEvent[]
  auditTrailIntact: boolean; canReopen: boolean
}
export type Field = { key: string; label: string; type: string; help: string | null; options: string[]; required: boolean; editable: boolean; value: unknown }
export type Section = { title: string; fields: Field[] }
export type FormView = {
  runId: string; caseId: string; caseNumber: number; caseTitle: string; status: string; taskNumber: number
  taskTitle: string; taskDescription: string | null; openedNote: string | null; canWork: boolean; editMode: boolean
  sections: Section[]
  buttons: { submit: string; sendBack: { label: string; to: Step[]; commentRequired: boolean } | null; reject: { label: string; reasonRequired: boolean } | null }
  attachments: { allowed: boolean; maxFiles: number; files: FileInfo[] }
}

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

let currentUser = localStorage.getItem('wg-user') || 'asha'
export const getUser = () => currentUser
export const setUser = (id: string) => {
  currentUser = id
  localStorage.setItem('wg-user', id)
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { 'X-User': currentUser }
  let payload: BodyInit | undefined
  if (body instanceof FormData) payload = body
  else if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }
  const res = await fetch('/api' + path, { method, headers, body: payload })
  const text = await res.text()
  const data = text ? JSON.parse(text) : null
  if (!res.ok) throw new ApiError(data?.message || `Something went wrong (${res.status})`, data?.fieldErrors || {}, res.status)
  return data as T
}

export const api = {
  people: () => call<Person[]>('GET', '/people'),
  app: () => call<AppInfo>('GET', '/app'),
  inbox: () => call<InboxItem[]>('GET', '/inbox'),
  cases: () => call<CaseSummary[]>('GET', '/cases'),
  start: () => call<CaseView>('POST', '/cases'),
  case: (id: string) => call<CaseView>('GET', `/cases/${id}`),
  reopenPreview: (id: string, step: string, mode: string) => call<Step[]>('POST', `/cases/${id}/reopen/preview`, { step, mode }),
  reopen: (id: string, step: string, mode: string, keepAnswers: boolean, reason: string) =>
    call<CaseView>('POST', `/cases/${id}/reopen`, { step, mode, keepAnswers, reason }),
  form: (runId: string, edit = false) => call<FormView>('GET', `/runs/${runId}/form?edit=${edit}`),
  draft: (runId: string, answers: Record<string, unknown>) => call<FormView>('POST', `/runs/${runId}/form`, { answers }),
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
      headers: { 'X-User': currentUser, 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      body: JSON.stringify({ text, model }),
      signal,
    })
    if (!res.ok || !res.body) {
      const data = await res.json().catch(() => null)
      throw new ApiError(data?.message || `Something went wrong (${res.status})`, {}, res.status)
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
  fileUrl: (id: string) => `/api/files/${id}?as=${encodeURIComponent(currentUser)}`,
}

export const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString() : '')
export const statusWord = (s: string | null) => (s ? s.charAt(0) + s.slice(1).toLowerCase().replace(/_/g, ' ') : '')
