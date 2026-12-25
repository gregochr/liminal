import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { useState } from 'react'
import { act, render, renderHook, screen, waitFor, within, fireEvent } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import SettingsScreen from './SettingsScreen.jsx'
import NotifyProvider from '../notify/NotifyProvider.jsx'
import { config as configApi, catalogue as catalogueApi, health, notifications } from '../api.js'
import { alertSupport, refreshAlerts, turnOffAlerts, turnOnAlerts } from '../push/alerts.js'
import { useSaveSettings } from '../settings/useSaveSettings.js'
import { useAlerts } from '../settings/useAlerts.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'
import { catalogue, config } from '../test/fixtures.js'

vi.mock('../api.js', () => ({
  config: { update: vi.fn() },
  catalogue: { get: vi.fn() },
  health: { check: vi.fn() },
  notifications: { key: vi.fn(), test: vi.fn() },
}))
vi.mock('../push/alerts.js', () => ({ alertSupport: vi.fn(), refreshAlerts: vi.fn(), turnOnAlerts: vi.fn(), turnOffAlerts: vi.fn() }))

const onSaved = vi.fn()
const onReload = vi.fn()
const onLogout = vi.fn()

function Harness({ cfg, ...props }) {
  const [draft, setDraft] = useState(null)
  const settings = useSaveSettings({ config: cfg, draft, setDraft, onSaved })
  const alerts = useAlerts(true, false)
  return (
    <SettingsScreen
      config={cfg}
      draft={draft}
      settings={settings}
      alerts={alerts}
      onReload={onReload}
      currentUser={{ username: 'chris' }}
      onLogout={onLogout}
      {...props}
    />
  )
}

// What the server confirms, if anything, when alerts are checked.
const confirms = (endpoint) => refreshAlerts.mockImplementation(async (readKey) => {
  await readKey()
  return endpoint
})

// The pickers wait for the catalogue: until it is read, nothing in them can be changed.
async function show(cfg = config()) {
  renderWithNotify(<Harness cfg={cfg} />)
  if (cfg) await waitFor(() => expect(row('Speaker Rooms')).toBeEnabled())
}

const row = (label) => screen.getByRole('button', { name: new RegExp(`^${label}`) })
const press = (name) => userEvent.click(screen.getByRole('button', { name }))
const open = (label) => userEvent.click(row(label))
const tick = (name) => userEvent.click(within(screen.getByRole('dialog')).getByRole('checkbox', { name: new RegExp(`^${name}`) }))
const pick = (name) => userEvent.click(within(screen.getByRole('dialog')).getByRole('radio', { name: new RegExp(`^${name}`) }))
const saved = () => configApi.update.mock.calls[0][0]

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
  catalogueApi.get.mockResolvedValue(catalogue())
  health.check.mockResolvedValue('ok')
  notifications.key.mockResolvedValue({ key: 'vapid' })
  alertSupport.mockReturnValue('ok')
  confirms(null)
  configApi.update.mockImplementation(async sent => sent)
})

describe('SettingsScreen: choosing', () => {
  it('saves nothing until asked, and offers no save while nothing has changed', async () => {
    await show()
    expect(screen.queryByRole('button', { name: 'Save settings' })).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('checkbox', { name: 'Sonos' }))

    expect(screen.getByRole('button', { name: 'Save settings' })).toBeEnabled()
    expect(configApi.update).not.toHaveBeenCalled()
  })

  it('sends the whole config, keeping fields it does not show', async () => {
    const before = config({ somethingNew: 'keep me' })
    await show(before)

    await userEvent.click(screen.getByRole('checkbox', { name: 'Philips Hue' }))
    await press('Save settings')

    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved()).toEqual({ ...before, hueEnabled: false })
    await waitFor(() => expect(onSaved).toHaveBeenCalledExactlyOnceWith(saved()))
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Save settings' })).not.toBeInTheDocument())
  })

  it('switches a service on and makes its choices in one save', async () => {
    await show(config({ sonosEnabled: false, sonosRooms: [], wakeFavourite: null, sleepFavourite: null }))

    await userEvent.click(screen.getByRole('checkbox', { name: 'Sonos' }))
    await open('Speaker Rooms')
    await tick('Bedroom')
    await press('Done')
    await open('Wake Up Favourite')
    await pick('Classic FM')
    await press('Done')
    await open('Sleep Favourite')
    await pick('Calm')
    await press('Done')
    await press('Save settings')

    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved()).toMatchObject({
      sonosEnabled: true,
      sonosRooms: [{ key: 'bedroom', name: 'Bedroom' }],
      wakeFavourite: { key: 'classic-fm', name: 'Classic FM' },
      sleepFavourite: { key: 'calm', name: 'Calm' },
    })
  })

  it('keeps the order of rooms: the first leads, and one can be moved up or removed', async () => {
    await show()
    await open('Speaker Rooms')
    await tick('Kitchen')
    const chosen = () => within(screen.getByRole('list', { name: /Chosen rooms/ })).getAllByRole('listitem').map(li => li.textContent)
    expect(chosen()).toEqual(['1. Bedroom (leads)Remove', '2. KitchenUpRemove'])

    await press('Move Kitchen up')
    expect(chosen()).toEqual(['1. Kitchen (leads)Remove', '2. BedroomUpRemove'])
    await press('Done')
    await press('Save settings')

    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved().sonosRooms.map(r => r.key)).toEqual(['kitchen', 'bedroom'])
  })

  it('moves the third room up past the second only, and can unchoose', async () => {
    const rooms = ['bedroom', 'kitchen', 'study'].map(key => ({ key, name: key }))
    await show(config({ sonosRooms: rooms }))
    await open('Speaker Rooms')

    await press('Move study up')
    await press('Remove Bedroom')
    await tick('Kitchen')
    await press('Done')
    await press('Save settings')

    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved().sonosRooms.map(r => r.key)).toEqual(['study'])
  })

  it('changes nothing when a picker is cancelled', async () => {
    await show()

    for (const label of ['Speaker Rooms', 'Sleep Favourite', 'Hue Rooms and Zones']) {
      await open(label)
      await press('Cancel')
    }

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save settings' })).not.toBeInTheDocument()
  })

  it('will not take a zone with one of its rooms, either way round', async () => {
    await show()
    await open('Hue Rooms and Zones')
    const box = (name) => screen.getByRole('checkbox', { name: new RegExp(`^${name}`) })
    expect(box('Upstairs')).toBeDisabled()
    expect(screen.getByText('Not with Bedroom lights')).toBeInTheDocument()

    await tick('Bedroom lights')
    await tick('Upstairs')

    expect(box('Bedroom lights')).toBeDisabled()
    expect(screen.getByText('Not with Upstairs')).toBeInTheDocument()
    expect(box('Hall')).toBeEnabled()
    await tick('Hall')
    await press('Done')
    await press('Save settings')
    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved().hueGroups).toEqual([
      { resource: 'zones/upstairs', name: 'Upstairs' },
      { resource: 'rooms/hall', name: 'Hall' },
    ])
  })

  it('saves the fade length from 5 to 90 minutes and the curve', async () => {
    await show()
    const slider = screen.getByLabelText(/Fade Duration/)
    expect(slider).toHaveAttribute('min', '5')
    expect(slider).toHaveAttribute('max', '90')

    fireEvent.change(slider, { target: { value: '37' } })
    await press('Simple')
    expect(screen.getByRole('button', { name: 'Simple' })).toHaveAttribute('aria-pressed', 'true')
    await press('Save settings')

    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved()).toMatchObject({ sleepMinutes: 37, sleepCurve: 'linear' })
  })

  it('shows the curve graph on request', async () => {
    await show()

    await press('About the advanced curve')

    expect(screen.getByText('HUE LIGHTING')).toBeInTheDocument()
  })

  it('hides the Hue choices while Hue is off', async () => {
    await show(config({ hueEnabled: false }))

    expect(screen.queryByRole('button', { name: /^Hue Rooms/ })).not.toBeInTheDocument()
  })
})

describe('SettingsScreen: choices that need attention', () => {
  it('warns that renaming an unpinned choice would lose it', async () => {
    await show(config({
      sonosRooms: [{ key: 'kitchen', name: 'Kitchen' }],
      sleepFavourite: { key: 'jazz', name: 'Jazz' },
      hueGroups: [{ resource: 'rooms/hall', name: 'Hall' }],
    }))

    for (const name of ['Kitchen', 'Jazz', 'Hall']) {
      expect(screen.getByText(new RegExp(`Renaming ${name} would lose this choice.*pin`))).toBeInTheDocument()
    }
    expect(screen.queryByText(/Renaming Classic FM/)).not.toBeInTheDocument()
  })

  it('keeps a choice that is not in the catalogue, marked missing, in the row and the picker', async () => {
    await show(config({
      sonosRooms: [{ key: 'attic', name: 'Attic' }],
      sleepFavourite: { key: 'gone', name: 'Gone FM' },
      hueGroups: [{ resource: 'rooms/shed', name: 'Shed' }],
    }))

    expect(row('Speaker Rooms')).toHaveTextContent('Attic (missing)')
    expect(row('Sleep Favourite')).toHaveTextContent('Gone FM (missing)')
    expect(row('Hue Rooms')).toHaveTextContent('Shed (missing)')
    expect(screen.getByText(/Gone FM is missing from Sonos/)).toBeInTheDocument()
    expect(screen.getByText(/Shed is missing from Hue/)).toBeInTheDocument()

    await open('Speaker Rooms')
    expect(screen.getByRole('dialog')).toHaveTextContent('Attic (leads) (missing from Sonos)')
    await press('Cancel')
    await open('Sleep Favourite')
    expect(screen.getByRole('radio', { name: 'Gone FM (missing from Sonos)' })).toBeChecked()
    await press('Cancel')
    await open('Hue Rooms')
    const shed = screen.getByRole('checkbox', { name: 'Shed (missing from Hue)' })
    expect(shed).toBeChecked()
    await userEvent.click(shed)
    await press('Done')
    await press('Save settings')
    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved().hueGroups).toEqual([])
    expect(saved().sleepFavourite).toEqual({ key: 'gone', name: 'Gone FM' })
  })

  it('shows but will not change the choices of an unavailable service, and saves the rest', async () => {
    catalogueApi.get.mockResolvedValue(catalogue({ sonos: { available: false, rooms: [], favourites: [] } }))
    renderWithNotify(<Harness cfg={config()} />)
    await waitFor(() => expect(row('Hue Rooms')).toBeEnabled())

    for (const label of ['Speaker Rooms', 'Wake Up Favourite', 'Sleep Favourite']) expect(row(label)).toBeDisabled()
    expect(row('Speaker Rooms')).toHaveTextContent('Bedroom')
    expect(row('Speaker Rooms')).not.toHaveTextContent('missing')
    expect(screen.getAllByText("Sonos can't be reached, so this can't be changed now.")).toHaveLength(3)

    fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value: '10' } })
    await press('Save settings')
    await waitFor(() => expect(configApi.update).toHaveBeenCalledTimes(1))
    expect(saved()).toEqual(config({ sleepMinutes: 10 }))
  })

  it('treats both as unavailable when the catalogue cannot be read', async () => {
    catalogueApi.get.mockRejectedValue(httpError(503))
    renderWithNotify(<Harness cfg={config()} />)

    await screen.findByText("Hue can't be reached, so this can't be changed now.")
    expect(row('Speaker Rooms')).toBeDisabled()
    expect(row('Hue Rooms')).toBeDisabled()
  })
})

describe('SettingsScreen: saving', () => {
  it("hands on the server's answer, not what was sent", async () => {
    const answer = config({ sleepMinutes: 41 })
    configApi.update.mockResolvedValue(answer)
    await show()
    fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value: '40' } })

    await press('Save settings')

    await waitFor(() => expect(onSaved).toHaveBeenCalledExactlyOnceWith(answer))
  })

  it('keeps what was typed and shows the field errors when a save fails', async () => {
    configApi.update.mockRejectedValue(httpError(400, 'Validation failed', {
      fields: { sleepMinutes: 'too long', 'sonosRooms[0].key': 'unknown', odd: 'no' },
    }))
    await show()
    fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value: '80' } })

    await press('Save settings')

    const lists = await screen.findAllByRole('alert')
    const errors = lists.find(el => el.classList.contains('field-errors'))
    expect(errors).toHaveTextContent('Sleep fade length: too long')
    expect(errors).toHaveTextContent('Speaker rooms: unknown')
    expect(errors).toHaveTextContent('odd: no')
    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('80')
    expect(screen.getByText("Couldn't save your settings")).toBeInTheDocument()
    expect(onSaved).not.toHaveBeenCalled()
  })

  it('shows a 503 reason with nothing saved, and Discard goes back', async () => {
    configApi.update.mockRejectedValue(httpError(503, 'Sonos cannot be checked'))
    await show()
    fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value: '80' } })

    await press('Save settings')
    expect(await screen.findByRole('alert')).toHaveTextContent('Sonos cannot be checked')
    expect(screen.getByRole('alert')).toHaveTextContent('Nothing was saved.')

    await press('Discard changes')
    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('35')
  })

  it.each([
    ['a lost answer', new TypeError('Failed to fetch'), 'It is not known whether they were saved. Save them again to be sure.'],
    ['an answer from a proxy', httpError(502), 'It is not known whether they were saved. Save them again to be sure.'],
    ['a refusal', httpError(409), 'Nothing was saved.'],
  ])('claims only what %s shows', async (_, problem, consequence) => {
    configApi.update.mockRejectedValue(problem)
    await show()
    fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value: '80' } })

    await press('Save settings')

    expect(await screen.findByRole('alert')).toHaveTextContent(consequence)
    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('80')
  })

  it('sends one save at a time, even when asked twice before the screen has caught up', async () => {
    configApi.update.mockReturnValue(new Promise(() => {}))
    const view = renderHook(
      () => useSaveSettings({ config: config(), draft: config(), setDraft: () => {}, onSaved }),
      { wrapper: NotifyProvider },
    )

    act(() => {
      view.result.current.save()
      view.result.current.save()
    })

    expect(configApi.update).toHaveBeenCalledTimes(1)
  })

  it('keeps a change made while the save was on its way', async () => {
    let answer
    configApi.update.mockReturnValue(new Promise(resolve => { answer = resolve }))
    await show()
    await userEvent.click(screen.getByRole('checkbox', { name: 'Philips Hue' }))
    await press('Save settings')
    expect(screen.getByRole('button', { name: 'Save settings' })).toBeDisabled()

    fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value: '20' } })
    answer(config())

    await waitFor(() => expect(screen.getByRole('button', { name: 'Save settings' })).toBeEnabled())
    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('20')
  })

  it('offers nothing to save over settings it could not load', async () => {
    await show(null)

    expect(screen.queryByRole('button', { name: /Speaker Rooms/ })).not.toBeInTheDocument()
    await press('Load settings again')
    expect(onReload).toHaveBeenCalledTimes(1)
  })

  it.each([['ok', 'connected'], ['error', 'not reachable']])('says %s in words, not only in colour', async (result, words) => {
    health.check.mockResolvedValue(result)
    await show()

    expect(await screen.findByRole('button', { name: `Health Check (chris): ${words}` })).toBeInTheDocument()
  })

  it('says not reachable when the server is not there', async () => {
    health.check.mockRejectedValue(new TypeError('Failed to fetch'))
    await show()

    expect(await screen.findByRole('button', { name: 'Health Check (chris): not reachable' })).toBeInTheDocument()
  })

  it('says in words that it is checking', async () => {
    health.check.mockReturnValue(new Promise(() => {}))
    await show()

    expect(screen.getByRole('button', { name: 'Health Check (chris): checking' })).toBeInTheDocument()
  })

  it('moves focus to the chosen rooms when the button pressed goes', async () => {
    await show()
    await open('Speaker Rooms')
    await tick('Kitchen')
    const list = () => screen.getByRole('list', { name: /Chosen rooms/ })

    screen.getByRole('button', { name: 'Move Kitchen up' }).focus()
    await userEvent.keyboard('{Enter}')
    expect(list()).toHaveFocus()

    screen.getByRole('button', { name: 'Remove Kitchen' }).focus()
    await userEvent.keyboard('{Enter}')
    expect(list()).toHaveFocus()
  })

  it('leaves focus on an Up button that stays', async () => {
    await show(config({ sonosRooms: [{ key: 'bedroom', name: 'Bedroom' }, { key: 'kitchen', name: 'Kitchen' }, { key: 'hall', name: 'Hall' }] }))
    await open('Speaker Rooms')
    const up = screen.getByRole('button', { name: 'Move Hall up' })

    up.focus()
    await userEvent.keyboard('{Enter}')

    expect(up).toHaveFocus()
  })

  it('checks health again on request, and signs out', async () => {
    health.check.mockResolvedValueOnce('error').mockResolvedValue('ok')
    await show()
    const pill = () => screen.getByRole('button', { name: /Health Check \(chris\)/ })
    await waitFor(() => expect(pill()).toHaveClass('error'))

    await userEvent.click(pill())
    await waitFor(() => expect(pill()).toHaveClass('ok'))

    await press('Sign Out')
    expect(onLogout).toHaveBeenCalledTimes(1)
  })
})

describe('SettingsScreen: the two favourites', () => {
  it('never carries one picker over to the other setting', async () => {
    await show(config({ wakeFavourite: { key: 'a', name: 'Alpha' }, sleepFavourite: { key: 'b', name: 'Beta' } }))
    await open('Wake Up Favourite')

    // Behind a modal dialog in a browser; jsdom still lets it be clicked.
    await open('Sleep Favourite')
    await press('Done')
    await press('Save settings')

    expect(saved().sleepFavourite).toEqual({ key: 'b', name: 'Beta' })
  })
})

describe('SettingsScreen: alerts', () => {
  const sendTest = async (devices) => {
    notifications.test.mockResolvedValue({ devices })
    await show()
    await press('Send a test alert')
  }

  it.each([
    [0, 'The test alert reached 0 devices. Nobody would be told if an alarm failed.'],
    [1, 'The test alert reached 1 device.'],
    [2, 'The test alert reached 2 devices.'],
  ])('says how many devices a test reached: %i', async (devices, message) => {
    await sendTest(devices)

    expect(await screen.findByText(message)).toHaveProperty('tagName', 'OUTPUT')
  })

  it('says when a test could not be sent', async () => {
    notifications.test.mockRejectedValue(httpError(500))
    await show()

    await press('Send a test alert')

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't send a test alert")
  })

  it('turns alerts on for this device with the server key', async () => {
    turnOnAlerts.mockResolvedValue('https://push/1')
    await show()
    expect(screen.getByText('Alerts are not on for this device.')).toBeInTheDocument()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn on alerts on this device' }))

    expect(await screen.findByText('Alerts are on for this device.')).toBeInTheDocument()
    expect(turnOnAlerts).toHaveBeenCalledExactlyOnceWith('vapid')
  })

  it('says when permission was not given', async () => {
    turnOnAlerts.mockResolvedValue(false)
    await show()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn on alerts on this device' }))

    expect(await screen.findByText(/Alerts were not allowed/)).toBeInTheDocument()
  })

  it('says when turning them on failed', async () => {
    turnOnAlerts.mockRejectedValue(new Error('push service refused'))
    await show()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn on alerts on this device' }))

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't turn on alerts on this device")
  })

  it('shows them on only once the server has confirmed the subscription', async () => {
    confirms('https://push/1')
    await show()

    expect(await screen.findByText('Alerts are on for this device.')).toBeInTheDocument()
  })

  it('offers to turn them on when the server has not confirmed it', async () => {
    refreshAlerts.mockRejectedValue(httpError(500))
    await show()

    expect(await screen.findByText("Couldn't confirm alerts with the server")).toBeInTheDocument()
    expect(screen.getByText('Alerts are not on for this device.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Turn on alerts on this device' })).toBeInTheDocument()
  })

  it('stays not on when turning them on was not confirmed', async () => {
    turnOnAlerts.mockRejectedValue(httpError(500))
    await show()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn on alerts on this device' }))

    await screen.findByRole('alert')
    expect(screen.getByText('Alerts are not on for this device.')).toBeInTheDocument()
  })

  it('turns alerts off for this device', async () => {
    confirms('https://push/1')
    turnOffAlerts.mockResolvedValue(undefined)
    await show()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn alerts off' }))

    expect(turnOffAlerts).toHaveBeenCalledTimes(1)
    expect(await screen.findByText('Alerts are not on for this device.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Turn on alerts on this device' })).toBeInTheDocument()
  })

  it.each([
    [false, 'Alerts are not on for this device.'],
    [true, 'Alerts are on for this device.'],
  ])('after a failed turning off with alerts still arriving %s, says so', async (stillOn, status) => {
    confirms('https://push/1')
    turnOffAlerts.mockRejectedValue(httpError(503, undefined, { stillOn }))
    await show()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn alerts off' }))

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't finish turning alerts off")
    expect(screen.getByText(status)).toBeInTheDocument()
  })

  it('says when the server has no key, and offers no way to turn them on', async () => {
    notifications.key.mockResolvedValue({ key: null })
    await show()

    expect(await screen.findByText(/not set up on the server/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Turn on alerts/ })).not.toBeInTheDocument()
  })

  it.each([
    ['blocked', /Alerts are blocked/],
    ['install', /add Liminal to the home screen/],
    ['unsupported', /cannot receive alerts/],
  ])('explains %s', async (support, words) => {
    alertSupport.mockReturnValue(support)
    await show()
    await waitFor(() => expect(notifications.key).toHaveBeenCalled())

    expect(screen.getByText(words)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Turn on alerts/ })).not.toBeInTheDocument()
  })

  it('carries on when the key cannot be read', async () => {
    notifications.key.mockRejectedValue(httpError(500))
    await show()

    expect(await screen.findByText("Couldn't confirm alerts with the server")).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Turn on alerts/ })).not.toBeInTheDocument()
  })
})

describe('SettingsScreen: a config with parts missing', () => {
  it('copes with no choices at all', async () => {
    await show({ sonosEnabled: true, hueEnabled: true, sleepMinutes: 35, sleepCurve: 'linear' })

    expect(screen.getAllByText('None chosen')).toHaveLength(4)
    for (const label of ['Speaker Rooms', 'Wake Up Favourite', 'Hue Rooms and Zones']) {
      await open(label)
      await press('Cancel')
    }
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('names no user when there is none, and ignores a health answer after leaving', async () => {
    let answer
    health.check.mockReturnValue(new Promise(resolve => { answer = resolve }))
    const view = renderWithNotify(<Harness cfg={null} currentUser={undefined} />)
    expect(screen.getByRole('button', { name: 'Health Check: checking' })).toBeInTheDocument()
    view.unmount()

    await act(async () => answer('ok'))

    expect(console.error).not.toHaveBeenCalled()
  })
})

describe('SettingsScreen: a service coming back', () => {
  const away = catalogue({ sonos: { available: false, rooms: [], favourites: [] } })
  const banner = (kind) => ({ kind, name: null })
  const ui = (banners) => (
    <NotifyProvider>
      <Harness cfg={config()} banners={banners} />
    </NotifyProvider>
  )
  const flush = () => act(async () => {})

  afterEach(() => vi.useRealTimers())

  it('reads the catalogue again every 30 s while one is unavailable, and stops once it is back', async () => {
    vi.useFakeTimers()
    catalogueApi.get.mockResolvedValueOnce(away).mockResolvedValueOnce(away).mockResolvedValue(catalogue())
    render(ui([]))
    await flush()
    expect(row('Speaker Rooms')).toBeDisabled()

    await act(() => vi.advanceTimersByTimeAsync(29999))
    expect(catalogueApi.get).toHaveBeenCalledTimes(1)
    await act(() => vi.advanceTimersByTimeAsync(1))
    expect(catalogueApi.get).toHaveBeenCalledTimes(2)
    await act(() => vi.advanceTimersByTimeAsync(30000))
    expect(row('Speaker Rooms')).toBeEnabled()

    await act(() => vi.advanceTimersByTimeAsync(120000))
    expect(catalogueApi.get).toHaveBeenCalledTimes(3)
  })

  it.each(['SONOS_UNREACHABLE', 'HUE_UNREACHABLE'])('reads it again as soon as %s goes', async (kind) => {
    const view = render(ui([banner(kind), banner('NO_ALERTS')]))
    await flush()
    view.rerender(ui([banner(kind)]))
    await flush()
    expect(catalogueApi.get).toHaveBeenCalledTimes(1)

    view.rerender(ui([]))
    await flush()

    expect(catalogueApi.get).toHaveBeenCalledTimes(2)
  })

  it('reads nothing again when a service goes away', async () => {
    const view = render(ui([]))
    await flush()

    view.rerender(ui([banner('SONOS_UNREACHABLE')]))
    await flush()

    expect(catalogueApi.get).toHaveBeenCalledTimes(1)
  })
})
