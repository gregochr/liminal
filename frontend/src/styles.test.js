import { describe, it, expect } from 'vitest'
import { readFileSync } from 'node:fs'

// jsdom draws nothing, so this only holds the rule: without it the switches and sliders show no keyboard focus.
describe('keyboard focus', () => {
  const css = readFileSync('src/styles.css', 'utf8')

  it.each(['.alarm-toggle input:focus-visible + .toggle-track', 'input[type=range]:focus-visible'])(
    'is drawn for %s', (selector) => {
      expect(css.slice(css.indexOf(selector)).split('}')[0]).toContain('outline: 2px solid')
      expect(css).toContain(selector)
    })
})
