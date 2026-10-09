import { describe, it, expect, vi, beforeEach } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import AlarmsScreen from './AlarmsScreen.jsx'
import { alarms as alarmsApi } from '../api.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'

vi.mock('../api.js', () => ({
  alarms: { create: vi.fn(), update: vi.fn(), delete: vi.fn(), toggleEnabled: vi.fn() },
}))

const config = { wakeServiceType: 'CLASSIC_FM', wakeStreamId: 'classicfm-calm' }

const existing = {
  id: 12,
  alarmType: 'RECURRING',
  days: ['MONDAY'],
  wakeTime: '07:00',
  startVolume: 10,
  targetVolume: 60,
  rampDurationMinutes: 20,
  enabled: true,
}

function renderScreen(alarmList = [], onRefresh = vi.fn()) {
  renderWithNotify(
    <AlarmsScreen alarmList={alarmList} onRefresh={onRefresh} playbackConfig={config} setScreen={() => {}} />,
  )
  return onRefresh
}

async function fillAndSaveNewAlarm() {
  await userEvent.click(screen.getByRole('button', { name: 'Add alarm' }))
  await userEvent.click(screen.getByRole('button', { name: 'Mon' }))
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
}

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
})

describe('AlarmsScreen: saving an alarm', () => {
  // THE regression. For five months every recurring save returned 400 and the modal just
  // sat there. One visible message would have caught it on day one.
  it('tells the user when the save is rejected, and says which field', async () => {
    alarmsApi.create.mockRejectedValue(
      httpError(400, 'Validation failed', { fields: { days: 'must not be empty' } }),
    )
    const onRefresh = renderScreen()

    await fillAndSaveNewAlarm()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't save the alarm")
    expect(alert).toHaveTextContent('Validation failed: days must not be empty')
    expect(alert).toHaveTextContent('The alarm was not created.')
    expect(console.error).toHaveBeenCalled()
    expect(onRefresh).not.toHaveBeenCalled()
  })

  it('keeps the modal open, with the input intact, so nothing the user entered is lost', async () => {
    alarmsApi.create.mockRejectedValue(httpError(500))
    renderScreen()

    await fillAndSaveNewAlarm()
    await screen.findByRole('alert')

    expect(screen.getByText('New Alarm')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Mon' })).toHaveClass('selected')
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled()
  })

  it('reports a failed edit as unsaved changes', async () => {
    alarmsApi.update.mockRejectedValue(new TypeError('Failed to fetch'))
    renderScreen([existing])

    await userEvent.click(screen.getByRole('button', { name: 'Edit alarm' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't save the alarm")
    expect(alert).toHaveTextContent('Your changes were not saved.')
    expect(alert).toHaveTextContent("Can't reach the Liminal server")
  })

  it('shows no error and refreshes the list when the save works', async () => {
    alarmsApi.create.mockResolvedValue({ id: 99 })
    const onRefresh = renderScreen()

    await fillAndSaveNewAlarm()

    await vi.waitFor(() => expect(onRefresh).toHaveBeenCalledTimes(1))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.queryByText('New Alarm')).not.toBeInTheDocument()
  })
})

describe('AlarmsScreen: other alarm actions', () => {
  it('tells the user when a delete failed', async () => {
    alarmsApi.delete.mockRejectedValue(httpError(500))
    renderScreen([existing])

    await userEvent.click(screen.getByRole('button', { name: 'Edit alarm' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't delete the alarm")
    expect(alert).toHaveTextContent('The alarm is still scheduled.')
  })

  it('tells the user when turning an alarm off failed', async () => {
    alarmsApi.toggleEnabled.mockRejectedValue(httpError(503))
    const onRefresh = renderScreen([existing])

    await userEvent.click(screen.getByRole('checkbox'))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't turn the alarm off")
    expect(alert).toHaveTextContent('The alarm is still on.')
    expect(onRefresh).not.toHaveBeenCalled()
  })
})
