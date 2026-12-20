import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'

import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDate } from '../../lib/labels.js'
import { PRIORITIES } from '../tickets/labels.js'

export const WEEKDAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']

/** "08:00" from 480; midnight at the end of the day is "24:00". */
export function clock(minutes) {
  return `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`
}

/** 480 from "08:00". A closing time of "00:00" means midnight at the end of the day. */
export function minutesOf(value, closing = false) {
  const [h, m] = value.split(':').map(Number)
  const minutes = h * 60 + m
  return closing && minutes === 0 ? 1440 : minutes
}

/** "Mon–Fri 08:00–18:00", grouping neighbouring days with the same hours. */
export function describeHours(days) {
  const byDay = new Map(days.map((d) => [d.weekday, d]))
  const parts = []
  let i = 1
  while (i <= 7) {
    const d = byDay.get(i)
    if (!d) {
      i++
      continue
    }
    let j = i
    while (j < 7 && byDay.get(j + 1)?.opens === d.opens && byDay.get(j + 1)?.closes === d.closes) j++
    const range = WEEKDAYS[i - 1].slice(0, 3) + (j > i ? `–${WEEKDAYS[j - 1].slice(0, 3)}` : '')
    parts.push(`${range} ${clock(d.opens)}–${clock(d.closes)}`)
    i = j + 1
  }
  return parts.join(', ') || 'Never open'
}

function useSetupAction(keys) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ path, method = 'POST', body }) => api(`/api/v1/${path}`, { method, body }),
    onSuccess: () => keys.forEach((key) => queryClient.invalidateQueries({ queryKey: [key] })),
  })
}

/** Targets per priority, business calendars and which calendar each team works to. */
export function ServiceLevelsPage() {
  const policy = useQuery({ queryKey: ['sla-policy'], queryFn: () => api('/api/v1/sla/policy') })
  const calendars = useQuery({ queryKey: ['calendars'], queryFn: () => api('/api/v1/calendars') })
  return (
    <>
      <PageHeader
        title="Service levels"
        description="How quickly tickets should get a first reply and be resolved, counted in each team’s business hours."
      />
      {(policy.isPending || calendars.isPending) && <InlineLoader />}
      {policy.isError && <Alert tone="error">{policy.error.message}</Alert>}
      <div className="space-y-6">
        {policy.data && <Targets key={JSON.stringify(policy.data)} policy={policy.data} />}
        {calendars.data && <TeamHours data={calendars.data} />}
        {calendars.data && <Calendars data={calendars.data} />}
      </div>
    </>
  )
}

// ---- Targets ----

function hours(minutes) {
  return minutes == null ? '' : String(Math.round((minutes / 60) * 100) / 100)
}

function Targets({ policy }) {
  const save = useSetupAction(['sla-policy'])
  const [warn, setWarn] = useState(String(policy.warnPercent))
  const [rows, setRows] = useState(
    policy.targets.map((t) => ({
      priority: t.priority,
      first: hours(t.firstResponseMinutes),
      resolution: hours(t.resolutionMinutes),
    })),
  )
  const [problem, setProblem] = useState(null)
  const edit = !policy.canEdit

  function set(i, field, value) {
    setRows((r) => r.map((row, j) => (j === i ? { ...row, [field]: value } : row)))
  }

  function submit(e) {
    e.preventDefault()
    const toMinutes = (v) => (v.trim() === '' ? null : Math.round(Number(v) * 60))
    const targets = rows.map((r) => ({
      priority: r.priority,
      firstResponseMinutes: toMinutes(r.first),
      resolutionMinutes: toMinutes(r.resolution),
    }))
    const bad = targets.some((t) =>
      [t.firstResponseMinutes, t.resolutionMinutes].some((m) => m !== null && (!Number.isFinite(m) || m < 1)),
    )
    if (bad) {
      setProblem('Enter each target in hours, such as 4 or 0.5, or leave it empty for no target.')
      return
    }
    setProblem(null)
    save.mutate({ path: 'sla/policy', method: 'PUT', body: { warnPercent: Number(warn), targets } })
  }

  return (
    <Card
      title="Targets"
      description="Hours of business time. Changes apply to new tickets and to tickets whose priority changes; running timers keep their target."
    >
      <form noValidate onSubmit={submit}>
        {(problem || save.isError) && (
          <Alert tone="error" className="mb-4">
            {problem ?? save.error.message}
          </Alert>
        )}
        {save.isSuccess && (
          <Alert tone="success" className="mb-4">
            Targets saved.
          </Alert>
        )}
        <table className="w-full text-left text-sm">
          <thead className="text-ink-soft">
            <tr>
              <th scope="col" className="py-2 pr-3 font-medium">
                Priority
              </th>
              <th scope="col" className="px-3 py-2 font-medium">
                First reply within (hours)
              </th>
              <th scope="col" className="py-2 pl-3 font-medium">
                Resolved within (hours)
              </th>
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {rows.map((r, i) => (
              <tr key={r.priority}>
                <th scope="row" className="py-2 pr-3 font-medium">
                  {PRIORITIES[r.priority].label}
                </th>
                <td className="px-3 py-2">
                  <HoursInput
                    label={`${PRIORITIES[r.priority].label}: first reply within (hours)`}
                    value={r.first}
                    disabled={edit}
                    onChange={(v) => set(i, 'first', v)}
                  />
                </td>
                <td className="py-2 pl-3">
                  <HoursInput
                    label={`${PRIORITIES[r.priority].label}: resolved within (hours)`}
                    value={r.resolution}
                    disabled={edit}
                    onChange={(v) => set(i, 'resolution', v)}
                  />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        <div className="mt-4 flex flex-wrap items-end gap-3">
          <SelectField
            label="Warn when this much is used"
            value={warn}
            disabled={edit}
            onChange={(e) => setWarn(e.target.value)}
          >
            {[50, 60, 70, 75, 80, 90].map((p) => (
              <option key={p} value={p}>
                {p}%
              </option>
            ))}
          </SelectField>
          {policy.canEdit && (
            <Button type="submit" loading={save.isPending}>
              Save targets
            </Button>
          )}
        </div>
      </form>
    </Card>
  )
}

function HoursInput({ label, value, onChange, disabled }) {
  return (
    <input
      aria-label={label}
      inputMode="decimal"
      value={value}
      disabled={disabled}
      placeholder="No target"
      onChange={(e) => onChange(e.target.value)}
      className="w-28 rounded-lg border border-line bg-surface px-3 py-1.5 tabular-nums disabled:bg-ground"
    />
  )
}

// ---- Which calendar each team uses ----

function TeamHours({ data }) {
  const save = useSetupAction(['calendars'])
  return (
    <Card
      title="Team business hours"
      description="Each team’s timers count only inside its calendar. A team without one counts around the clock."
    >
      {save.isError && (
        <Alert tone="error" className="mb-4">
          {save.error.message}
        </Alert>
      )}
      {data.teams.length === 0 ? (
        <p className="text-sm text-ink-soft">No support teams yet.</p>
      ) : (
        <ul className="-my-1 divide-y divide-line">
          {data.teams.map((team) => (
            <li key={team.id} className="flex flex-wrap items-center justify-between gap-3 py-2.5 text-sm">
              <span className="font-medium">{team.name}</span>
              <select
                aria-label={`Business hours for ${team.name}`}
                className="h-10 rounded-lg border border-line bg-surface px-3 disabled:opacity-60"
                value={team.calendarId ?? ''}
                disabled={!data.canEdit || save.isPending}
                onChange={(e) =>
                  save.mutate({
                    path: `teams/${team.id}/calendar`,
                    method: 'PUT',
                    body: { calendarId: e.target.value || null },
                  })
                }
              >
                <option value="">Around the clock ({data.organizationTimeZone})</option>
                {data.calendars.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.name}
                  </option>
                ))}
              </select>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

// ---- Calendars ----

function Calendars({ data }) {
  const [editing, setEditing] = useState(null)
  return (
    <Card
      title="Business calendars"
      description="Opening hours and holidays in one time zone. Time outside them doesn’t count towards any target."
      actions={
        data.canEdit &&
        editing === null && (
          <Button variant="secondary" onClick={() => setEditing('new')}>
            Add a calendar
          </Button>
        )
      }
    >
      {editing === 'new' && (
        <CalendarForm
          calendar={{ name: '', timeZone: data.organizationTimeZone, days: weekdays(), holidays: [] }}
          onDone={() => setEditing(null)}
        />
      )}
      {data.calendars.length === 0 && editing !== 'new' ? (
        <p className="text-sm text-ink-soft">No calendars yet, so every team counts around the clock.</p>
      ) : (
        <ul className="-my-1 divide-y divide-line">
          {data.calendars.map((c) =>
            editing === c.id ? (
              <li key={c.id} className="py-3">
                <CalendarForm calendar={c} onDone={() => setEditing(null)} />
              </li>
            ) : (
              <li key={c.id} className="flex flex-wrap items-start justify-between gap-3 py-3 text-sm">
                <span>
                  <span className="font-medium">{c.name}</span>
                  <span className="block text-ink-soft">
                    {describeHours(c.days)} · {c.timeZone}
                  </span>
                  <span className="block text-ink-soft">
                    {c.holidays.length === 0
                      ? 'No holidays'
                      : `${c.holidays.length} ${c.holidays.length === 1 ? 'holiday' : 'holidays'}`}{' '}
                    · {c.teams.length === 0 ? 'No team uses it' : `Used by ${c.teams.map((t) => t.name).join(', ')}`}
                  </span>
                </span>
                {data.canEdit && (
                  <Button variant="secondary" aria-label={`Edit ${c.name}`} onClick={() => setEditing(c.id)}>
                    Edit
                  </Button>
                )}
              </li>
            ),
          )}
        </ul>
      )}
    </Card>
  )
}

function weekdays() {
  return [1, 2, 3, 4, 5].map((weekday) => ({ weekday, opens: 540, closes: 1020 }))
}

function zones() {
  try {
    return Intl.supportedValuesOf('timeZone')
  } catch {
    return ['UTC', 'Europe/London', 'America/Toronto']
  }
}

function CalendarForm({ calendar, onDone }) {
  const save = useSetupAction(['calendars'])
  const remove = useSetupAction(['calendars'])
  const [name, setName] = useState(calendar.name)
  const [timeZone, setTimeZone] = useState(calendar.timeZone)
  const [days, setDays] = useState(() => {
    const byDay = new Map(calendar.days.map((d) => [d.weekday, d]))
    return WEEKDAYS.map((_, i) => {
      const d = byDay.get(i + 1)
      return { weekday: i + 1, open: Boolean(d), opens: clock(d?.opens ?? 540), closes: clock(d?.closes ?? 1020) }
    })
  })
  const [holidays, setHolidays] = useState(calendar.holidays)
  const [holidayDay, setHolidayDay] = useState('')
  const [holidayName, setHolidayName] = useState('')
  const fieldError = (field) =>
    save.error instanceof ApiError ? save.error.fieldErrors.find((f) => f.field === field)?.message : undefined
  const zoneList = zones()

  function submit(e) {
    e.preventDefault()
    const body = {
      name,
      timeZone,
      days: days
        .filter((d) => d.open)
        .map((d) => ({ weekday: d.weekday, opens: minutesOf(d.opens), closes: minutesOf(d.closes, true) })),
      holidays,
    }
    save.mutate(calendar.id ? { path: `calendars/${calendar.id}`, method: 'PUT', body } : { path: 'calendars', body }, {
      onSuccess: onDone,
    })
  }

  function addHoliday() {
    if (!holidayDay || !holidayName.trim()) return
    setHolidays((h) =>
      [...h.filter((x) => x.day !== holidayDay), { day: holidayDay, name: holidayName.trim() }].sort((a, b) =>
        a.day.localeCompare(b.day),
      ),
    )
    setHolidayDay('')
    setHolidayName('')
  }

  return (
    <form noValidate onSubmit={submit} className="space-y-4 rounded-lg border border-line bg-ground/50 p-4 text-sm">
      {(save.isError || remove.isError) && !fieldError('name') && (
        <Alert tone="error">{(save.error ?? remove.error).message}</Alert>
      )}
      <div className="grid gap-3 sm:grid-cols-2">
        <TextField
          label="Name"
          value={name}
          maxLength={80}
          error={fieldError('name')}
          onChange={(e) => setName(e.target.value)}
        />
        <SelectField label="Time zone" value={timeZone} onChange={(e) => setTimeZone(e.target.value)}>
          {(zoneList.includes(timeZone) ? zoneList : [timeZone, ...zoneList]).map((z) => (
            <option key={z} value={z}>
              {z}
            </option>
          ))}
        </SelectField>
      </div>
      <fieldset>
        <legend className="font-medium">Opening hours</legend>
        <ul className="mt-2 space-y-2">
          {days.map((d, i) => (
            <li key={d.weekday} className="flex flex-wrap items-center gap-3">
              <label className="flex w-32 items-center gap-2">
                <input
                  type="checkbox"
                  checked={d.open}
                  onChange={(e) =>
                    setDays((all) => all.map((x, j) => (j === i ? { ...x, open: e.target.checked } : x)))
                  }
                />
                {WEEKDAYS[i]}
              </label>
              {d.open ? (
                <>
                  <input
                    type="time"
                    aria-label={`${WEEKDAYS[i]} opens`}
                    value={d.opens}
                    onChange={(e) =>
                      setDays((all) => all.map((x, j) => (j === i ? { ...x, opens: e.target.value } : x)))
                    }
                    className="rounded-lg border border-line bg-surface px-2 py-1"
                  />
                  <span aria-hidden="true">to</span>
                  <input
                    type="time"
                    aria-label={`${WEEKDAYS[i]} closes`}
                    value={d.closes}
                    onChange={(e) =>
                      setDays((all) => all.map((x, j) => (j === i ? { ...x, closes: e.target.value } : x)))
                    }
                    className="rounded-lg border border-line bg-surface px-2 py-1"
                  />
                </>
              ) : (
                <span className="text-ink-soft">Closed</span>
              )}
            </li>
          ))}
        </ul>
        {fieldError('days') && <p className="mt-2 text-bad">{fieldError('days')}</p>}
      </fieldset>
      <fieldset>
        <legend className="font-medium">Holidays</legend>
        {holidays.length === 0 ? (
          <p className="mt-1 text-ink-soft">None.</p>
        ) : (
          <ul className="mt-2 flex flex-wrap gap-2">
            {holidays.map((h) => (
              <li
                key={h.day}
                className="inline-flex items-center gap-2 rounded-full border border-line bg-surface px-3 py-1"
              >
                <time dateTime={h.day}>{formatDate(h.day)}</time> {h.name}
                <button
                  type="button"
                  className="cursor-pointer text-bad underline"
                  aria-label={`Remove ${h.name}`}
                  onClick={() => setHolidays((all) => all.filter((x) => x.day !== h.day))}
                >
                  Remove
                </button>
              </li>
            ))}
          </ul>
        )}
        <div className="mt-3 flex flex-wrap items-end gap-2">
          <TextField label="Date" type="date" value={holidayDay} onChange={(e) => setHolidayDay(e.target.value)} />
          <TextField
            label="Holiday name"
            value={holidayName}
            maxLength={80}
            onChange={(e) => setHolidayName(e.target.value)}
          />
          <Button variant="secondary" onClick={addHoliday}>
            Add holiday
          </Button>
        </div>
        {fieldError('holidays') && <p className="mt-2 text-bad">{fieldError('holidays')}</p>}
      </fieldset>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" loading={save.isPending}>
          {calendar.id ? 'Save calendar' : 'Add calendar'}
        </Button>
        <Button variant="secondary" onClick={onDone}>
          Cancel
        </Button>
        {calendar.id && (
          <Button
            variant="danger"
            className="ml-auto"
            loading={remove.isPending}
            onClick={() => remove.mutate({ path: `calendars/${calendar.id}`, method: 'DELETE' }, { onSuccess: onDone })}
          >
            Delete calendar
          </Button>
        )}
      </div>
      {calendar.teams?.length > 0 && (
        <p className="text-ink-soft">
          <Badge>In use</Badge> Changing the hours also changes how open tickets in{' '}
          {calendar.teams.map((t) => t.name).join(' and ')} are counted.
        </p>
      )}
    </form>
  )
}
