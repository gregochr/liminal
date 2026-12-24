import { describe, it, expect, vi } from 'vitest'
import { useState } from 'react'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import Modal from './Modal.jsx'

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

  it('stays open for a click or a key inside it', async () => {
    await open()

    await userEvent.click(screen.getByRole('button', { name: 'Inside' }))
    await userEvent.keyboard('a')

    expect(onClose).not.toHaveBeenCalled()
  })

  it.each([
    ['Escape', () => userEvent.keyboard('{Escape}')],
    ['a click outside', () => userEvent.click(document.querySelector('.modal-backdrop'))],
  ])('closes on %s and gives focus back', async (_, act) => {
    await open()

    await act()

    expect(onClose).toHaveBeenCalledTimes(1)
    expect(screen.getByRole('button', { name: 'Open' })).toHaveFocus()
  })
})
