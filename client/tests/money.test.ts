import { test } from 'node:test'
import assert from 'node:assert/strict'
import { currency, currencySign, formatMoney, setCurrency } from '../src/money.ts'

test('money starts in rupees and follows the workspace setting', () => {
  assert.equal(currency(), 'INR')
  assert.equal(currencySign('INR', 'en-IN'), '₹')
  setCurrency('USD')
  assert.equal(currency(), 'USD')
  assert.equal(currencySign(undefined, 'en-US'), '$')
  setCurrency('nonsense')
  assert.equal(currency(), 'USD', 'a bad code leaves the setting alone')
  setCurrency('INR')
})

test('amounts read with their sign, and cents only when there are some', () => {
  assert.equal(formatMoney(1250, 'USD', 'en-US'), '$1,250')
  assert.equal(formatMoney(1250.5, 'USD', 'en-US'), '$1,250.50')
  assert.equal(formatMoney(-40, 'EUR', 'en-US'), '-€40')
})
