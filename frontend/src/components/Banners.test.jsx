import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import Banners from './Banners.jsx'

const sentences = () => [...document.querySelectorAll('.banner')].map(e => e.textContent)

describe('Banners', () => {
  it.each([
    ['SONOS_UNREACHABLE', null, "Liminal can't reach Sonos, so music may not play."],
    ['HUE_UNREACHABLE', null, "Liminal can't reach the Hue lights, so they may not change."],
    ['ROOM_OFFLINE', 'Kitchen', 'Kitchen is offline and will not play.'],
    ['ROOM_OFFLINE', null, 'A chosen speaker is offline and will not play.'],
    ['ROOM_MISSING', 'Kitchen', 'Kitchen is no longer in Sonos, so choose your rooms again in Settings.'],
    ['ROOM_MISSING', null, 'A chosen room is no longer in Sonos, so choose your rooms again in Settings.'],
    ['FAVOURITE_MISSING', 'Calm', 'Calm is no longer in Sonos, so choose another in Settings.'],
    ['FAVOURITE_MISSING', null, 'A chosen favourite is no longer in Sonos, so choose another in Settings.'],
    ['LIGHT_MISSING', 'Hall', 'Hall is no longer in Hue, so choose your lights again in Settings.'],
    ['LIGHT_MISSING', null, 'A chosen light is no longer in Hue, so choose your lights again in Settings.'],
    ['NOT_SET_UP', null, 'An alarm is on but something it needs has not been chosen, so check Settings.'],
    ['NO_ALERTS', null, 'No device has alerts on, so nobody will be told if an alarm fails. Turn them on in Settings.'],
    ['A_NEW_ONE', null, 'Something needs your attention, so check Settings.'],
  ])('says %s (%s) in one sentence', (kind, name, sentence) => {
    render(<Banners banners={[{ kind, name }]} down={false} unsaved={false} />)

    expect(sentences()).toEqual([sentence])
  })

  it('announces politely, and is empty when all is well', () => {
    render(<Banners banners={[]} down={false} unsaved={false} />)

    expect(document.querySelector('.banners')).toHaveAttribute('aria-live', 'polite')
    expect(sentences()).toEqual([])
  })

  it('says that live updates are off, and that settings are unsaved', () => {
    render(<Banners banners={[]} down unsaved />)

    expect(screen.getByText(/Live updates are off/)).toBeInTheDocument()
    expect(screen.getByText('Your settings have changes that are not saved.')).toBeInTheDocument()
  })
})

describe('Banners: a stop that gave up', () => {
  it.each([
    ['the Bedroom speaker', 'the Bedroom speaker'],
    ['the lounge lights', 'the lounge lights'],
    [null, 'a room or light'],
  ])('is an alert naming %s', (name, said) => {
    render(<Banners banners={[{ kind: 'STOP_FAILED', name }]} down={false} unsaved={false} />)

    expect(screen.getByRole('alert')).toHaveTextContent(
      `Liminal could not stop ${said}. It may still be on. Press Stop again on the Transitions screen.`)
  })

  it('leaves other banners to wait their turn', () => {
    render(<Banners banners={[{ kind: 'NO_ALERTS', name: null }]} down={false} unsaved={false} />)

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
