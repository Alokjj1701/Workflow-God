// Shared pieces for tables of answers (editable and read-only): find, sort, pages, totals and CSV.
// Everything here works from the columns the workflow defines, so a new column, a renamed one or a
// different type needs no screen changes.
import { useEffect, useMemo, useState } from 'react'
import { Icon } from './ui'

import { GridColumn, GridRow, Sort, csvText, viewItems } from './gridLogic'
export { cellText, compareCells, errorRow, totals } from './gridLogic'
export type { GridColumn, GridRow, Sort } from './gridLogic'

export const PAGE_SIZE = 25

/** The rows to show: found, sorted and paged, each with its place in the real list. */
export function useGridView(rows: GridRow[], cols: GridColumn[], focusIndex?: number | null) {
  const [find, setFind] = useState('')
  const [sort, setSort] = useState<Sort>(null)
  const [page, setPage] = useState(0)
  const words = find.trim().toLowerCase()
  const items = useMemo(() => viewItems(rows, cols, words, sort), [rows, cols, words, sort])
  const pages = Math.max(1, Math.ceil(items.length / PAGE_SIZE))
  const safePage = Math.min(page, pages - 1)
  // Bring a given row (a new one, or one with a problem) onto the page.
  useEffect(() => {
    if (focusIndex === null || focusIndex === undefined) return
    const at = items.findIndex((it) => it.index === focusIndex)
    if (at >= 0) setPage(Math.floor(at / PAGE_SIZE))
  }, [focusIndex, items.length])
  useEffect(() => { setPage(0) }, [words, sort?.key, sort?.dir])
  const shown = items.slice(safePage * PAGE_SIZE, safePage * PAGE_SIZE + PAGE_SIZE)
  const toggleSort = (key: string) => setSort((s) => (!s || s.key !== key ? { key, dir: 'asc' } : s.dir === 'asc' ? { key, dir: 'desc' } : null))
  return { find, setFind, sort, setSort, toggleSort, page: safePage, setPage, pages, items, shown, filtered: !!words }
}

export function SortHeader({ col, sort, onSort, children, className }: {
  col: GridColumn; sort: Sort; onSort: (key: string) => void; children?: React.ReactNode; className?: string
}) {
  const on = sort?.key === col.key
  return (
    <th scope="col" className={className} aria-sort={on ? (sort!.dir === 'asc' ? 'ascending' : 'descending') : 'none'}>
      <button type="button" className="grid-sort" onClick={() => onSort(col.key)} title={`Sort by ${col.label}`}>
        {col.label}{children}
        <span className={'grid-sort-mark' + (on ? ' on' : '')} aria-hidden="true">{on ? (sort!.dir === 'asc' ? <Icon.up /> : <Icon.down />) : <Icon.down />}</span>
      </button>
    </th>
  )
}

export function GridTools({ label, total, view, csv }: {
  label: string; total: number; view: ReturnType<typeof useGridView>; csv?: () => void
}) {
  if (total <= 10 && !view.sort && !csv) return null
  return (
    <div className="grid-tools">
      {total > 10 && (
        <input className="input sm" type="search" maxLength={200} placeholder="Find in this table" value={view.find} onChange={(e) => view.setFind(e.target.value)} aria-label={`Find in ${label}`} />
      )}
      {view.sort && <button type="button" className="btn ghost sm" onClick={() => view.setSort(null)}>Back to the original order</button>}
      {view.filtered && <span className="muted small" aria-live="polite">{view.items.length} of {total} rows match</span>}
      <span className="spacer" />
      {csv && total > 0 && <button type="button" className="btn ghost sm" onClick={csv}><Icon.down /> Download as CSV</button>}
    </div>
  )
}

export function GridPager({ view, label }: { view: ReturnType<typeof useGridView>; label: string }) {
  if (view.pages <= 1) return null
  const from = view.page * PAGE_SIZE + 1
  const to = Math.min(view.items.length, from + PAGE_SIZE - 1)
  return (
    <nav className="grid-pager" aria-label={`Pages of ${label}`}>
      <button type="button" className="btn ghost sm" disabled={view.page === 0} onClick={() => view.setPage(view.page - 1)}><Icon.back /> Earlier rows</button>
      <span className="muted small" aria-live="polite">Rows {from} to {to} of {view.items.length}</span>
      <button type="button" className="btn ghost sm" disabled={view.page >= view.pages - 1} onClick={() => view.setPage(view.page + 1)}>Later rows <Icon.arrow /></button>
    </nav>
  )
}

/** Saves the table as a CSV file, for a spreadsheet. */
export function downloadCsv(name: string, rows: GridRow[], cols: GridColumn[]) {
  const blob = new Blob(['\ufeff' + csvText(rows, cols)], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = (name.replace(/[^\w\- ]+/g, '').trim().replace(/\s+/g, '-').toLowerCase() || 'table') + '.csv'
  a.click()
  window.setTimeout(() => URL.revokeObjectURL(a.href), 1000)
}
