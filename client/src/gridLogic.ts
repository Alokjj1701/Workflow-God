// The plain logic behind tables of answers, with no screen code, so it can be tested on its own
// (npm test). Everything works from the columns a workflow defines.

export type GridColumn = { key: string; label: string; type: string }
export type GridRow = Record<string, unknown>
export type Sort = { key: string; dir: 'asc' | 'desc' } | null
export type Item = { row: GridRow; index: number }

const NUMERIC = new Set(['number', 'money'])

export const blank = (v: unknown) => v === null || v === undefined || v === '' || (Array.isArray(v) && v.length === 0)

/** Plain text for a cell, for finding, sorting and CSV. */
export function cellText(col: GridColumn, v: unknown): string {
  if (blank(v)) return ''
  if (col.type === 'yes_no') return v ? 'Yes' : 'No'
  if (col.type === 'file' && Array.isArray(v)) return v.map((f) => (f as { name?: string }).name || '').join(', ')
  if (Array.isArray(v)) return v.map(String).join(', ')
  if (typeof v === 'object') return JSON.stringify(v)
  return String(v)
}

/** Compares two cells by the column's type. Empty cells always go last. */
export function compareCells(col: GridColumn, a: unknown, b: unknown): number {
  const ea = blank(a), eb = blank(b)
  if (ea || eb) return ea === eb ? 0 : ea ? 1 : -1
  if (NUMERIC.has(col.type)) return Number(a) - Number(b)
  if (col.type === 'yes_no') return (a ? 1 : 0) - (b ? 1 : 0)
  return cellText(col, a).localeCompare(cellText(col, b), undefined, { numeric: true, sensitivity: 'base' })
}

/** The rows to show after finding and sorting, each with its place in the real list. Empty cells stay last either way. */
export function viewItems(rows: GridRow[], cols: GridColumn[], find: string, sort: Sort): Item[] {
  const words = find.trim().toLowerCase()
  let list: Item[] = rows.map((row, index) => ({ row, index }))
  if (words) list = list.filter(({ row }) => cols.some((c) => cellText(c, row[c.key]).toLowerCase().includes(words)))
  if (sort) {
    const col = cols.find((c) => c.key === sort.key)
    if (col) {
      list = [...list].sort((x, y) => {
        const ex = blank(x.row[col.key]), ey = blank(y.row[col.key])
        if (ex !== ey) return ex ? 1 : -1
        return (sort.dir === 'asc' ? 1 : -1) * compareCells(col, x.row[col.key], y.row[col.key]) || x.index - y.index
      })
    }
  }
  return list
}

/** Sums of number and money columns, or null when there are none to add up. */
export function totals(rows: GridRow[], cols: GridColumn[]): Record<string, number> | null {
  const numeric = cols.filter((c) => NUMERIC.has(c.type))
  if (!numeric.length || rows.length < 2) return null
  const out: Record<string, number> = {}
  for (const c of numeric) out[c.key] = rows.reduce((s, r) => s + (blank(r[c.key]) || isNaN(Number(r[c.key])) ? 0 : Number(r[c.key])), 0)
  return out
}

/** A CSV file's text. Cells that look like spreadsheet formulas are kept as text; plain numbers stay numbers. */
export function csvText(rows: GridRow[], cols: GridColumn[]): string {
  const cell = (s: string) => {
    const safe = /^[=+\-@\t\r]/.test(s) && !/^-?\d+(\.\d+)?$/.test(s) ? "'" + s : s
    return /[",\n\r]/.test(safe) ? '"' + safe.replace(/"/g, '""') + '"' : safe
  }
  return [cols.map((c) => cell(c.label)).join(','), ...rows.map((r) => cols.map((c) => cell(cellText(c, r[c.key]))).join(','))].join('\r\n')
}

/** The row a table's error message points at ("…, row 3: …"), counted from 0. */
export function errorRow(error?: string | null): number | null {
  const m = error?.match(/row (\d+)/)
  return m ? Number(m[1]) - 1 : null
}
