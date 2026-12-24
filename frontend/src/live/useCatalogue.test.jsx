import { describe, it, expect, vi } from 'vitest'
import { act } from '@testing-library/react'
import { catalogue as catalogueApi } from '../api.js'
import { useCatalogue } from './useCatalogue.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'

vi.mock('../api.js', () => ({ catalogue: { get: vi.fn() } }))

function Probe() {
  useCatalogue()
  return null
}

describe('useCatalogue: after the screen has gone', () => {
  it.each([
    ['an answer', (resolve) => resolve({})],
    ['a failure', (_, reject) => reject(httpError(500))],
  ])('ignores %s', async (_, settle) => {
    const log = vi.spyOn(console, 'error').mockImplementation(() => {})
    let resolve
    let reject
    catalogueApi.get.mockReturnValue(new Promise((yes, no) => { resolve = yes; reject = no }))
    const view = renderWithNotify(<Probe />)
    view.unmount()

    await act(async () => settle(resolve, reject))

    expect(log).not.toHaveBeenCalled()
  })
})
