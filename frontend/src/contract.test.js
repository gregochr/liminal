import { describe, it, expect, vi, beforeEach } from 'vitest'
import { alarms, catalogue, config, events, notifications, sleep } from './api.js'
import { describeError } from './notify/describeError.js'
import { sessionDetail, stopGaveUp } from './session/text.js'
import { clashOf, fieldName, hueChoices } from './settings/choices.js'

// Every body and status here was copied from liminal's own backend, run on localhost against stand-ins
// for sonos-service and hue-service.
const json = (status, body) => new Response(body, { status, headers: { 'Content-Type': 'application/json' } })
const empty = (status) => new Response(null, { status, headers: { 'Content-Length': '0' } })

const CONFIG = '{"sonosEnabled":true,"sonosRooms":[{"key":"bedroom","name":"Bedroom"}],"wakeFavourite":{"key":"classic","name":"Classic FM"},"sleepFavourite":{"key":"calm","name":"Calm Radio"},"sleepMinutes":20,"sleepCurve":"linear","hueEnabled":true,"hueGroups":[{"resource":"zones/upstairs","name":"Upstairs"}]}'
const CATALOGUE = '{"sonos":{"available":true,"rooms":[{"key":"bedroom","name":"Bedroom","volumeCap":40,"pinned":true},{"key":"kitchen","name":"Kitchen","volumeCap":null,"pinned":false}],"favourites":[{"key":"classic","name":"Classic FM","pinned":true}]},"hue":{"available":true,"rooms":[{"resource":"rooms/bedroom","name":"Bedroom lights","pinned":true}],"zones":[{"resource":"zones/upstairs","name":"Upstairs","pinned":true,"rooms":["rooms/bedroom"]}]}}'
const ALARM = '{"id":1,"alarmType":"RECURRING","days":["MONDAY","FRIDAY"],"date":null,"wakeTime":"07:00:00","startVolume":10,"targetVolume":50,"rampDurationMinutes":20,"enabled":true}'
const REFUSED = '{"fields":{"sleepMinutes":"Choose between 5 and 90 minutes.","sleepCurve":"Choose linear or logarithmic."},"error":"Please check what you entered."}'
const SLEEPING = '{"phase":"RUNNING","volume":10,"targetVolume":null,"startAt":"2026-12-25T04:16:06Z","endAt":"2026-12-25T04:21:06Z"}'

// The stand-in for hue-service would not let its ramp go, so the stop gave up after a minute. The banner's name
// is worded as the backend now words it.
const GAVE_UP = '{"sleep":{"phase":"ENDED","volume":20,"targetVolume":null,"startAt":"2026-12-25T04:40:32Z","endAt":"2026-12-25T04:41:39.125696Z"},"wakes":[],"snoozes":[],"banners":[{"kind":"STOP_FAILED","name":"the Upstairs lights"}]}'
// Stop pressed again: the planned end is back.
const AGAIN = '{"sleep":{"phase":"STOPPING","volume":20,"targetVolume":null,"startAt":"2026-12-25T04:40:32Z","endAt":"2026-12-25T04:45:32Z"},"wakes":[],"snoozes":[],"banners":[{"kind":"STOP_FAILED","name":"the Upstairs lights"}]}'

beforeEach(() => vi.stubGlobal('fetch', vi.fn()))
const answers = (response) => fetch.mockResolvedValueOnce(response)

describe('what the backend really answers', () => {
  it('reads settings, the catalogue and an alarm as the screens use them', async () => {
    answers(json(200, CONFIG))
    expect(await config.get()).toMatchObject({ sleepMinutes: 20, hueGroups: [{ resource: 'zones/upstairs' }] })

    answers(json(200, CATALOGUE))
    const offered = hueChoices(await catalogue.get())
    expect(clashOf(offered[0], new Set(['zones/upstairs']), offered)).toBe('Upstairs')

    answers(json(201, ALARM))
    expect(await alarms.create({})).toMatchObject({ id: 1, wakeTime: '07:00:00', days: ['MONDAY', 'FRIDAY'] })
  })

  it('takes the empty answers', async () => {
    answers(empty(202))
    await expect(sleep.start()).resolves.toBeNull()
    answers(empty(201))
    await expect(notifications.subscribe({})).resolves.toBeNull()
    answers(empty(204))
    await expect(alarms.delete(1)).resolves.toBeNull()
  })

  it('reads the other answers', async () => {
    answers(json(200, '{"key":null}'))
    expect(await notifications.key()).toEqual({ key: null })
    answers(json(200, '{"devices":0}'))
    expect(await notifications.test()).toEqual({ devices: 0 })
    answers(json(200, '{"outcome":"NO_SESSION"}'))
    expect(await sleep.stop()).toEqual({ outcome: 'NO_SESSION' })
    answers(json(200, '{"expiresInSeconds":60,"ticket":"abc"}'))
    expect(await events.ticket()).toMatchObject({ ticket: 'abc' })
  })

  it('names each refused field', async () => {
    answers(json(400, REFUSED))

    const error = await config.update({}).catch(e => e)

    expect(Object.keys(error.fields).map(fieldName)).toEqual(['Sleep fade length', 'Fade curve'])
    expect(describeError(error))
      .toBe('Please check what you entered: Choose between 5 and 90 minutes.; Choose linear or logarithmic.')
  })

  it('passes a refusal on in its own words', async () => {
    answers(json(409, '{"error":"This alarm is not ringing, so there is nothing to snooze."}'))

    const error = await alarms.snooze(1).catch(e => e)

    expect(describeError(error)).toBe('This alarm is not ringing, so there is nothing to snooze.')
  })

  it('reads a stop that gave up, and one being tried again', () => {
    const gaveUp = JSON.parse(GAVE_UP)
    expect(stopGaveUp(gaveUp.banners)).toBe(true)
    expect(sessionDetail(gaveUp.sleep)).toContain('Fade ended at')
    expect(sessionDetail(JSON.parse(AGAIN).sleep)).toBe('Volume 20%')
  })

  it('words a running sleep from the state event', () => {
    expect(sessionDetail(JSON.parse(SLEEPING))).toMatch(/^Volume 10% \u00b7 Fade ends at /)
  })
})
