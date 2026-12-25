import { describe, it, expect, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import LoginScreen from './LoginScreen.jsx'
import { auth, setToken } from '../api.js'

vi.mock('../api.js', () => ({ auth: { login: vi.fn(), register: vi.fn() }, setToken: vi.fn() }))

const onLogin = vi.fn()
const button = (name) => screen.getByRole('button', { name })

async function fill() {
  await userEvent.type(screen.getByLabelText('Username'), 'chris')
  await userEvent.type(screen.getByLabelText('Password'), 'test-password')
}

describe('LoginScreen', () => {
  it.each([[{ token: 'jwt' }], ['jwt']])('signs in with the answer %o', async (answer) => {
    auth.login.mockResolvedValue(answer)
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    await waitFor(() => expect(onLogin).toHaveBeenCalledTimes(1))
    expect(auth.login).toHaveBeenCalledExactlyOnceWith('chris', 'test-password')
    expect(setToken).toHaveBeenCalledExactlyOnceWith('jwt')
  })

  it.each([
    ['Phone', 'Phone', { token: 'jwt' }],
    ['', 'chris', 'jwt'],
  ])('registers with display name "%s" as %s', async (typed, sent, answer) => {
    auth.register.mockResolvedValue(answer)
    render(<LoginScreen onLogin={onLogin} />)
    await userEvent.click(button('Create Account'))
    await fill()
    if (typed) await userEvent.type(screen.getByLabelText('Display Name'), typed)

    await userEvent.click(screen.getByText('Create Account', { selector: '[type=submit]' }))

    await waitFor(() => expect(onLogin).toHaveBeenCalledTimes(1))
    expect(auth.register).toHaveBeenCalledExactlyOnceWith('chris', sent, 'test-password')
    expect(setToken).toHaveBeenCalledExactlyOnceWith('jwt')
  })

  it('says why signing in failed, and clears it on switching', async () => {
    auth.login.mockRejectedValue(new Error('no'))
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    expect(await screen.findByText('Invalid username or password.')).toBeInTheDocument()
    await userEvent.click(button('Create Account'))
    expect(screen.queryByText('Invalid username or password.')).not.toBeInTheDocument()
    await userEvent.click(button('Sign In'))
    expect(screen.queryByLabelText('Display Name')).not.toBeInTheDocument()
  })

  it('says why registering failed', async () => {
    auth.register.mockRejectedValue(new Error('no'))
    render(<LoginScreen onLogin={onLogin} />)
    await userEvent.click(button('Create Account'))
    await fill()

    await userEvent.click(screen.getByText('Create Account', { selector: '[type=submit]' }))

    expect(await screen.findByText('Registration failed. Username may already exist.')).toBeInTheDocument()
    expect(onLogin).not.toHaveBeenCalled()
  })

  // The sentence and status AuthController really answers with when an account is locked out.
  it('passes on a lock-out as the server words it', async () => {
    auth.login.mockRejectedValue(Object.assign(new Error('Too many failed attempts. Try again later.'), { status: 429 }))
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    expect(await screen.findByRole('alert')).toHaveTextContent('Too many failed attempts. Try again later.')
  })

  it.each([
    ['no answer at all', new TypeError('Failed to fetch')],
    ['a server error', Object.assign(new Error('HTTP 502'), { status: 502 })],
  ])('does not blame the password for %s', async (_, problem) => {
    auth.login.mockRejectedValue(problem)
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    expect(await screen.findByRole('alert')).toHaveTextContent("Liminal can't be reached.")
  })

  it('shows and hides the password, and waits while signing in', async () => {
    auth.login.mockReturnValue(new Promise(() => {}))
    render(<LoginScreen onLogin={onLogin} />)
    await fill()

    await userEvent.click(button('Show password'))
    expect(screen.getByLabelText('Password')).toHaveAttribute('type', 'text')
    await userEvent.click(button('Hide password'))
    expect(screen.getByLabelText('Password')).toHaveAttribute('type', 'password')
    await userEvent.click(button('Sign In'))

    expect(button('Loading...')).toBeDisabled()
  })
})
