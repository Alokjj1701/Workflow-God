import { useEffect, useState } from 'react'
import { api, SavedView } from './api'
import { Icon, haptic } from './ui'

export type Filters = Record<string, string | number | boolean | null>

// Saved searches and filters for one screen: one click puts them back, and each person keeps their own.
export function SavedViewsBar({ screen, current, onApply }: { screen: 'home' | 'work'; current: Filters; onApply: (f: Filters) => void }) {
  const [views, setViews] = useState<SavedView[]>([])
  const [naming, setNaming] = useState(false)
  const [name, setName] = useState('')
  const [error, setError] = useState('')

  useEffect(() => { api.views(screen).then(setViews).catch(() => setViews([])) }, [screen])

  const same = (f: Filters) => {
    const keys = new Set([...Object.keys(f), ...Object.keys(current)])
    return [...keys].every((k) => (f[k] ?? '') === (current[k] ?? ''))
  }
  const save = async () => {
    setError('')
    try {
      const v = await api.saveView(screen, name, current)
      setViews((vs) => [...vs.filter((x) => x.name.toLowerCase() !== v.name.toLowerCase()), v].sort((a, b) => a.name.localeCompare(b.name)))
      setNaming(false)
      setName('')
      haptic('success')
    } catch (e) {
      setError((e as Error).message)
    }
  }
  const remove = async (v: SavedView) => {
    await api.deleteView(v.id).catch(() => undefined)
    setViews((vs) => vs.filter((x) => x.id !== v.id))
  }

  return (
    <div className="saved-views" role="group" aria-label="Saved views">
      {views.map((v) => (
        <span key={v.id} className={'tag saved-view' + (same(v.filters) ? ' on' : '')}>
          <button type="button" className="chip-btn" aria-pressed={same(v.filters)} onClick={() => onApply(v.filters)}>{v.name}</button>
          <button type="button" className="saved-x" aria-label={`Remove saved view ${v.name}`} onClick={() => remove(v)}><Icon.x /></button>
        </span>
      ))}
      {naming ? (
        <form className="saved-new" onSubmit={(e) => { e.preventDefault(); if (name.trim()) save() }}>
          <input className="input sm" autoFocus maxLength={60} placeholder="Name this view" value={name} onChange={(e) => setName(e.target.value)} aria-label="Name for the saved view"
            onKeyDown={(e) => { if (e.key === 'Escape') setNaming(false) }} />
          <button className="btn primary sm" disabled={!name.trim()}><Icon.check /> Save</button>
          <button type="button" className="btn ghost sm" onClick={() => setNaming(false)}>Cancel</button>
        </form>
      ) : (
        <button type="button" className="btn ghost sm" onClick={() => setNaming(true)}><Icon.plus /> Save this view</button>
      )}
      {error && <span className="field-error" role="alert"><Icon.alert />{error}</span>}
    </div>
  )
}
