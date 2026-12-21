// Times in plain words, relative to now. No screen code, so it can be tested on its own (npm test).

/** "just now", "5m ago", "3h ago", "2d ago" for the past; "in 20m", "in 3h", "in 2d" for the future; a date beyond a week. */
export function ago(iso: string | null, now: number = Date.now()) {
  if (!iso) return ''
  const s = (now - new Date(iso).getTime()) / 1000
  if (s < -45) return ahead(-s, iso)
  if (s < 45) return 'just now'
  const m = s / 60
  if (m < 60) return `${Math.round(m)}m ago`
  const h = m / 60
  if (h < 24) return `${Math.round(h)}h ago`
  const d = h / 24
  if (d < 7) return `${Math.round(d)}d ago`
  return new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })
}
// A time still to come, like a due date: "in 20m", "in 3h", "in 2d", or the date.
function ahead(s: number, iso: string) {
  const m = s / 60
  if (m < 60) return `in ${Math.round(m)}m`
  const h = m / 60
  if (h < 24) return `in ${Math.round(h)}h`
  const d = h / 24
  if (d < 7) return `in ${Math.round(d)}d`
  return new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })
}

