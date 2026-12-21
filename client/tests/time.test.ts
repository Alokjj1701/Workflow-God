import { test } from 'node:test'
import assert from 'node:assert/strict'
import { ago } from '../src/time.ts'

const now = Date.parse('2026-12-21T12:00:00Z')
const at = (sec: number) => new Date(now + sec * 1000).toISOString()

test('past times read as ago', () => {
  assert.equal(ago(at(-10), now), 'just now')
  assert.equal(ago(at(-5 * 60), now), '5m ago')
  assert.equal(ago(at(-3 * 3600), now), '3h ago')
  assert.equal(ago(at(-2 * 86400), now), '2d ago')
  assert.equal(ago(null, now), '')
})

test('times still to come read as in, not "just now"', () => {
  assert.equal(ago(at(20 * 60), now), 'in 20m')
  assert.equal(ago(at(3 * 3600), now), 'in 3h')
  assert.equal(ago(at(2 * 86400), now), 'in 2d')
  assert.equal(ago(at(30), now), 'just now')
})
