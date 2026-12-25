import { afterEach } from 'vitest'
import { cleanup } from '@testing-library/react'
import '@testing-library/jest-dom/vitest'

// Vitest runs without globals, so Testing Library cannot register its own
// afterEach cleanup. Without this, rendered trees leak between tests.
afterEach(() => {
  cleanup()
})

// Node 25 ships an experimental global `localStorage` that, without a backing file, is a
// stub with no methods, and it shadows jsdom's. api.js reads the token from localStorage at
// import time, so the same suite would pass on Node 20 (CI) and crash on a newer local
// Node. A plain in-memory Storage makes it identical everywhere. Defined directly rather
// than with vi.stubGlobal so a test's vi.unstubAllGlobals() cannot take it away.
class MemoryStorage {
  #items = new Map()
  get length() { return this.#items.size }
  key(i) { return [...this.#items.keys()][i] ?? null }
  getItem(k) { return this.#items.has(String(k)) ? this.#items.get(String(k)) : null }
  setItem(k, v) { this.#items.set(String(k), String(v)) }
  removeItem(k) { this.#items.delete(String(k)) }
  clear() { this.#items.clear() }
}
Object.defineProperty(globalThis, 'localStorage', { value: new MemoryStorage(), configurable: true, writable: true })

// jsdom has the dialog element but not its methods. This gives them the parts a test can see: `open`, the
// `cancel` event that Escape raises on a modal dialog, and the `close` event. Making the page behind inert
// is the browser's own work and is not imitated.
if (globalThis.HTMLDialogElement && !HTMLDialogElement.prototype.showModal) {
  const listeners = new WeakMap()
  HTMLDialogElement.prototype.showModal = function showModal() {
    this.setAttribute('open', '')
    const escape = (event) => {
      if (event.key === 'Escape') this.dispatchEvent(new Event('cancel', { cancelable: true }))
    }
    listeners.set(this, escape)
    this.ownerDocument.addEventListener('keydown', escape)
  }
  HTMLDialogElement.prototype.close = function close() {
    if (!this.open) return
    this.removeAttribute('open')
    this.ownerDocument.removeEventListener('keydown', listeners.get(this))
    queueMicrotask(() => this.dispatchEvent(new Event('close')))
  }
}
