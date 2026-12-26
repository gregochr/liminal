import { describe, it, expect, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import LoginScreen from './LoginScreen.jsx'
import { auth, setToken } from '../api.js'
import { httpError } from '../test/renderWithNotify.jsx'

vi.mock('../api.js', () => ({ auth: { login: vi.fn(), register: vi.fn() }, setToken: vi.fn() }))

const onLogin = vi.fn()
const button = (name) => screen.getByRole('button', { name })

async function fill() {
  await userEvent.type(screen.getByLabelText('Username'), 'chris')
  await userEvent.type(screen.getByLabelText('Password'), 'test-password')
}

describe('LoginScreen', () => {
  it('signs in with the token the server answers', async () => {
    auth.login.mockResolvedValue({ token: 'jwt' })
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    await waitFor(() => expect(onLogin).toHaveBeenCalledTimes(1))
    expect(auth.login).toHaveBeenCalledExactlyOnceWith('chris', 'test-password')
    expect(setToken).toHaveBeenCalledExactlyOnceWith('jwt')
  })

  it.each([
    ['Phone', 'Phone'],
    ['', 'chris'],
  ])('registers with display name "%s" as %s', async (typed, sent) => {
    auth.register.mockResolvedValue({ token: 'jwt' })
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
    auth.login.mockRejectedValue(httpError(401))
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
    auth.register.mockRejectedValue(httpError(409))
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
    ['a page that is not the app\'s', new Error('The answer was not from the Liminal server.')],
  ])('does not blame the password for %s', async (_, problem) => {
    auth.login.mockRejectedValue(problem)
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    expect(await screen.findByRole('alert')).toHaveTextContent("Liminal can't be reached.")
  })

  it.each([
    ['a page from a proxy', '<html>Sign in to the network</html>'],
    ['an empty token', { token: '' }],
    ['no body', null],
  ])('does not sign in on %s', async (_, answer) => {
    auth.login.mockResolvedValue(answer)
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    expect(await screen.findByRole('alert')).toHaveTextContent("Liminal can't be reached.")
    expect(setToken).not.toHaveBeenCalled()
    expect(onLogin).not.toHaveBeenCalled()
  })

  it.each([
    [httpError(401, 'Invalid username or password'), 'Invalid username or password'],
    [httpError(409, 'Username already taken: chris'), 'Username already taken: chris'],
    [httpError(503, 'Sign-in is switched off for now.'), 'Sign-in is switched off for now.'],
    [httpError(400, 'Please check what you entered.', { fields: { password: 'Too short.' } }),
      'Please check what you entered: Too short.'],
  ])("shows the server's own sentence (%#)", async (problem, sentence) => {
    auth.login.mockRejectedValue(problem)
    render(<LoginScreen onLogin={onLogin} />)

    await fill()
    await userEvent.click(button('Sign In'))

    expect((await screen.findByRole('alert')).textContent).toBe(sentence)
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
