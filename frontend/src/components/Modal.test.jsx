import { describe, it, expect, vi } from 'vitest'
import { useState } from 'react'
import { act, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import Modal from './Modal.jsx'
import NotifyProvider from '../notify/NotifyProvider.jsx'
import { useNotify } from '../notify/useNotify.js'

const onClose = vi.fn()

function Opener() {
  const [open, setOpen] = useState(false)
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>Open</button>
      {open && (
        <Modal title="Pick" onClose={() => { onClose(); setOpen(false) }}>
          <button type="button">Inside</button>
        </Modal>
      )}
    </>
  )
}

describe('Modal', () => {
  const open = async () => {
    render(<Opener />)
    await userEvent.click(screen.getByRole('button', { name: 'Open' }))
  }

  it('is a labelled dialog that takes focus', async () => {
    await open()

    expect(screen.getByRole('dialog', { name: 'Pick' })).toHaveFocus()
  })

  it('is opened as a modal dialog, so that the page behind is inert', async () => {
    const showModal = vi.spyOn(HTMLDialogElement.prototype, 'showModal')

    await open()

    expect(showModal.mock.contexts).toContain(screen.getByRole('dialog'))
  })

  it('tells its owner when the browser closes it by itself', async () => {
    await open()

    await act(async () => screen.getByRole('dialog').close())

    expect(onClose).toHaveBeenCalledTimes(1)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('stays when a close event arrives for a dialog that is open again', async () => {
    await open()

    // StrictMode closes and reopens at once, and the first close is reported afterwards.
    fireEvent(screen.getByRole('dialog'), new Event('close'))

    expect(onClose).not.toHaveBeenCalled()
  })

  it('shows notices inside itself while open, and outside again afterwards', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    function Fail() {
      const notify = useNotify()
      return <button type="button" onClick={() => notify.actionFailed('It failed', new Error('no'))}>Fail</button>
    }
    function Page() {
      const [shown, setShown] = useState(true)
      return shown ? <Modal title="Pick" onClose={() => setShown(false)}><Fail /></Modal> : null
    }
    render(<NotifyProvider><Page /></NotifyProvider>)

    await userEvent.click(screen.getByRole('button', { name: 'Fail' }))
    expect(screen.getByRole('dialog')).toContainElement(screen.getByRole('alert'))

    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('alert')).toBeInTheDocument()
  })

  it('stays open for a click or a key inside it', async () => {
    await open()

    await userEvent.click(screen.getByRole('button', { name: 'Inside' }))
    await userEvent.keyboard('a')

    expect(onClose).not.toHaveBeenCalled()
  })

  it.each([
    ['Escape', () => userEvent.keyboard('{Escape}')],
    ['a click outside', () => userEvent.click(document.querySelector('.modal-backdrop'))],
  ])('closes on %s and gives focus back', async (_, close) => {
    await open()

    await close()

    expect(onClose).toHaveBeenCalledTimes(1)
    expect(screen.getByRole('button', { name: 'Open' })).toHaveFocus()
  })
})
