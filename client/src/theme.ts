// Light / dark theme. The choice is saved; with none saved, the system setting decides.
// index.html applies it before first paint so the page never flashes the wrong theme.

export type Theme = 'light' | 'dark'
const KEY = 'wg-theme'
const BG: Record<Theme, string> = { dark: '#07080c', light: '#eee6d5' }

export function currentTheme(): Theme {
  return document.documentElement.dataset.theme === 'light' ? 'light' : 'dark'
}

function apply(theme: Theme) {
  document.documentElement.dataset.theme = theme
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', BG[theme])
}

/** Switch theme; the new one grows as a circle from `from` (the switch) where the browser can. */
export function setTheme(theme: Theme, from?: { x: number; y: number }) {
  localStorage.setItem(KEY, theme)
  const doc = document as Document & { startViewTransition?: (cb: () => void) => { ready: Promise<void> } }
  const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches
  if (!doc.startViewTransition || still || !from) { apply(theme); return }
  const r = Math.hypot(Math.max(from.x, innerWidth - from.x), Math.max(from.y, innerHeight - from.y))
  const t = doc.startViewTransition(() => apply(theme))
  t.ready.then(() => {
    document.documentElement.animate(
      { clipPath: [`circle(0px at ${from.x}px ${from.y}px)`, `circle(${r}px at ${from.x}px ${from.y}px)`] },
      { duration: 650, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', pseudoElement: '::view-transition-new(root)' },
    )
  }).catch(() => {})
}

// Follow the system while the person hasn't chosen.
window.matchMedia('(prefers-color-scheme: light)').addEventListener('change', (e) => {
  if (!localStorage.getItem(KEY)) apply(e.matches ? 'light' : 'dark')
})
