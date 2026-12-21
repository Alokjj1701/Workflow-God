// How money fields show: in the workspace's currency, which an admin picks on the set-up screen.
// Kept as one module-level setting because read-only views format values in plain functions, outside React.

let current = 'INR'

/** Sets the currency every money field shows in. App calls this once it knows who is signed in. */
export function setCurrency(code: string | null | undefined) {
  if (code && /^[A-Z]{3}$/.test(code)) current = code
}

export function currency() {
  return current
}

/** The sign for a currency in the reader's own locale, such as ₹ or $, or the code itself when it has none. */
export function currencySign(code = current, locale?: string): string {
  try {
    const part = new Intl.NumberFormat(locale, { style: 'currency', currency: code, currencyDisplay: 'narrowSymbol' })
      .formatToParts(0).find((p) => p.type === 'currency')
    return part?.value || code
  } catch {
    return code
  }
}

/** A money amount to read, such as ₹1,250 or ₹1,250.50: whole amounts without the decimals. */
export function formatMoney(value: number, code = current, locale?: string): string {
  const digits = Number.isInteger(value) ? 0 : 2
  try {
    return new Intl.NumberFormat(locale, { style: 'currency', currency: code, currencyDisplay: 'narrowSymbol', minimumFractionDigits: digits, maximumFractionDigits: digits }).format(value)
  } catch {
    return `${code} ${value.toLocaleString(locale)}`
  }
}
