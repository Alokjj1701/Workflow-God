// The build guide: the few things every workflow needs, worked out from the draft itself,
// so it shows where a new workflow stands and what to do next, in plain words.
import { Model, WorkflowDef, placementKey } from './model'

export type GuideTarget = { tab: 'flow' | 'fields' | 'people' | 'settings'; select?: string } | 'review'
export type GuideStep = { key: string; title: string; why: string; done: boolean; detail?: string; action: string; target: GuideTarget }

export const questionCount = (m: Model, taskKey: string) => {
  const t = m.tasks[taskKey]
  if (!t) return 0
  return new Set(t.form.flatMap((sec) => [...(sec.include ? (m.questionSets[sec.include]?.fields || []) : []), ...(sec.fields || [])].map(placementKey))).size
}

export function guideSteps(m: Model, main: WorkflowDef | undefined, check: { errors: number; failing: number; checked: boolean }, unpublished: number): GuideStep[] {
  const a = m.app
  const teams = Object.keys(m.groups)
  const taskSteps = (main?.steps || []).filter((s) => !s.isSubflow && m.tasks[s.task])
  const unassigned = taskSteps.filter((s) => !m.tasks[s.task].assigned_to)
  const noQuestions = taskSteps.filter((s) => questionCount(m, s.task) === 0)
  const names = (l: typeof taskSteps) => l.slice(0, 3).map((s) => m.tasks[s.task].title).join(', ') + (l.length > 3 ? ` and ${l.length - 3} more` : '')

  return [
    {
      key: 'about', title: "Say what it's for", action: 'Add a description', target: { tab: 'settings' },
      why: 'One sentence shown under its name on the start screen, so people pick the right workflow.',
      done: !!a?.description?.trim(),
    },
    {
      key: 'teams', title: 'Set up the teams', action: 'Add teams', target: { tab: 'settings' },
      why: 'Each step is done by a team. Everyone in the team sees the task in their queue and one of them takes it.',
      done: teams.length > 0, detail: teams.length ? `${teams.length} ${teams.length === 1 ? 'team' : 'teams'}: ${teams.slice(0, 4).join(', ')}` : undefined,
    },
    {
      key: 'steps', title: 'Lay out the steps', action: unassigned.length ? 'Pick a team' : 'Add a step',
      target: { tab: 'flow', select: unassigned[0]?.task },
      why: 'The order work happens in, from the person who starts a case to the last sign-off. Give every step a team.',
      done: taskSteps.length > 0 && unassigned.length === 0,
      detail: taskSteps.length === 0 ? undefined : unassigned.length ? `No team yet: ${names(unassigned)}` : `${taskSteps.length} ${taskSteps.length === 1 ? 'step' : 'steps'}`,
    },
    {
      key: 'questions', title: 'Ask the right questions', action: 'Add questions', target: { tab: 'flow', select: noQuestions[0]?.task },
      why: 'Each step shows a form. Ask only what that person needs to answer, and show earlier answers read-only.',
      done: taskSteps.length > 0 && noQuestions.length === 0,
      detail: noQuestions.length && taskSteps.length ? `No questions yet: ${names(noQuestions)}` : undefined,
    },
    {
      key: 'check', title: 'Check and preview it', action: 'Check it', target: 'review',
      why: 'Workflow God checks every step can be reached and finished, and you can see each form as people will.',
      done: check.checked && check.errors === 0 && check.failing === 0,
      detail: !check.checked ? undefined : check.errors ? `${check.errors} ${check.errors === 1 ? 'problem' : 'problems'} to fix` : check.failing ? `${check.failing} walk-throughs failing` : undefined,
    },
    {
      key: 'publish', title: 'Publish', action: 'Review & publish', target: 'review',
      why: 'Nothing changes for people until you publish. New cases use the new version; running ones can move over later.',
      done: unpublished === 0, detail: unpublished ? `${unpublished} unpublished ${unpublished === 1 ? 'change' : 'changes'}` : undefined,
    },
  ]
}
