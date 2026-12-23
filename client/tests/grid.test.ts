// Run with: npm test
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { cellText, compareCells, csvText, errorRow, totals, viewItems, type GridColumn } from '../src/gridLogic.ts'

const cols: GridColumn[] = [
  { key: 'item', label: 'Item', type: 'text' },
  { key: 'amount', label: 'Amount', type: 'money' },
  { key: 'paid', label: 'Paid', type: 'yes_no' },
  { key: 'when', label: 'When', type: 'date' },
]
const rows = [
  { item: 'Laptop 10', amount: 1200, paid: true, when: '2027-02-01' },
  { item: 'laptop 9', amount: 900, paid: false },
  { item: 'Desk', amount: null, paid: true, when: '2026-12-01' },
  { item: 'Chair', amount: 150 },
]

test('sorting follows the column type and keeps empty cells last', () => {
  const byAmount = viewItems(rows, cols, '', { key: 'amount', dir: 'asc' }).map((i) => i.index)
  assert.deepEqual(byAmount, [3, 1, 0, 2])
  const byAmountDesc = viewItems(rows, cols, '', { key: 'amount', dir: 'desc' }).map((i) => i.index)
  assert.deepEqual(byAmountDesc, [0, 1, 3, 2])
  // Text sorts naturally (9 before 10) and ignores case.
  const byItem = viewItems(rows, cols, '', { key: 'item', dir: 'asc' }).map((i) => rows[i.index].item)
  assert.deepEqual(byItem, ['Chair', 'Desk', 'laptop 9', 'Laptop 10'])
  assert.deepEqual(viewItems(rows, cols, '', { key: 'when', dir: 'asc' }).map((i) => i.index), [2, 0, 1, 3])
  assert.ok(compareCells(cols[2], true, false) > 0)
})

test("finding matches any column and keeps each row's real place", () => {
  const found = viewItems(rows, cols, '  LAPTOP ', null)
  assert.deepEqual(found.map((i) => i.index), [0, 1])
  assert.deepEqual(viewItems(rows, cols, 'yes', null).map((i) => i.index), [0, 2])
  // A column the version no longer has is simply not searched.
  assert.deepEqual(viewItems(rows, [cols[0]], '1200', null), [])
})

test('an unknown sort column or new column type does no harm', () => {
  assert.equal(viewItems(rows, cols, '', { key: 'gone', dir: 'asc' }).length, 4)
  assert.equal(cellText({ key: 'x', label: 'X', type: 'something_new' }, { a: 1 }), '{"a":1}')
})

test('totals add up number and money columns, skipping blanks', () => {
  assert.deepEqual(totals(rows, cols), { amount: 2250 })
  assert.equal(totals(rows.slice(0, 1), cols), null)
  assert.equal(totals(rows, [cols[0]]), null)
})

test('CSV keeps formulas as text and quotes what needs quoting', () => {
  const csv = csvText([{ item: '=HYPERLINK("x")', amount: 5, paid: false }, { item: 'a, "b"', amount: -3 }, { item: '-cmd' }], cols)
  const lines = csv.split('\r\n')
  assert.equal(lines[0], 'Item,Amount,Paid,When')
  assert.equal(lines[1], `"'=HYPERLINK(""x"")",5,No,`)
  assert.equal(lines[2], `"a, ""b""",-3,,`)
  assert.equal(lines[3], `'-cmd,,,`)
})

test('a table error names the row it is about', () => {
  assert.equal(errorRow('Cost breakdown, row 3: Item is required'), 2)
  assert.equal(errorRow('Add at least one row'), null)
  assert.equal(errorRow(undefined), null)
})
