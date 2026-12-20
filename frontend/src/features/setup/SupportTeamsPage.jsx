import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'

import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { roleLabel } from '../../lib/labels.js'
import { can, useMe } from '../auth/session.js'
import { useStaff, useTeams } from '../tickets/TicketsPage.jsx'

export const ASSIGNMENT = {
  MANUAL: 'New tickets wait in Unassigned until someone takes them.',
  ROUND_ROBIN: 'New tickets go to each available member in turn.',
  FEWEST_OPEN: 'New tickets go to the available member with the fewest open tickets.',
}

/** Support teams and who is on them. Admins create teams; team leads edit their own. */
export function SupportTeamsPage() {
  const teams = useTeams()
  return (
    <>
      <PageHeader
        title="Support teams"
        description="Tickets go to a team, and only its members can be assigned them."
      />
      {teams.isPending && <InlineLoader />}
      {teams.isError && <Alert tone="error">{teams.error.message}</Alert>}
      {teams.data && (
        <div className="space-y-6">
          {teams.data.canCreate && <NewTeam />}
          {teams.data.teams.map((t) => (
            <TeamCard key={t.id} team={t} canArchive={teams.data.canCreate} />
          ))}
        </div>
      )}
    </>
  )
}

function useTeamAction() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ path, method = 'POST', body }) => api(`/api/v1/teams${path}`, { method, body }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['teams'] })
      queryClient.invalidateQueries({ queryKey: ['staff'] })
    },
  })
}

function NewTeam() {
  const action = useTeamAction()
  const [name, setName] = useState('')
  const error = action.error instanceof ApiError ? action.error.fieldErrors[0]?.message : null
  return (
    <Card title="New team">
      <form
        noValidate
        className="flex flex-wrap items-end gap-3"
        onSubmit={(e) => {
          e.preventDefault()
          action.mutate({ path: '', body: { name } }, { onSuccess: () => setName('') })
        }}
      >
        <TextField
          label="Name"
          value={name}
          maxLength={80}
          error={error ?? (action.isError ? action.error.message : undefined)}
          onChange={(e) => setName(e.target.value)}
          className="min-w-64 flex-1"
        />
        <Button type="submit" loading={action.isPending}>
          Add team
        </Button>
      </form>
    </Card>
  )
}

function TeamCard({ team, canArchive }) {
  const { data: me } = useMe()
  const staff = useStaff()
  const action = useTeamAction()
  const [editing, setEditing] = useState(false)
  const [details, setDetails] = useState({ name: team.name, description: team.description ?? '' })
  const [chosen, setChosen] = useState(() => new Set(team.members.map((m) => m.userId)))
  const people = staff.data ?? []

  return (
    <Card
      title={
        <span className="inline-flex items-center gap-2">
          {team.name}
          {team.archived && <Badge>Archived</Badge>}
        </span>
      }
      description={`${team.description ? `${team.description} ` : ''}${team.openTickets} open ${team.openTickets === 1 ? 'ticket' : 'tickets'}.`}
      actions={
        <div className="flex gap-2">
          {team.canEdit && !team.archived && (
            <Button variant="secondary" onClick={() => setEditing(!editing)}>
              {editing ? 'Done' : 'Edit'}
            </Button>
          )}
          {canArchive && (
            <Button
              variant="secondary"
              loading={action.isPending && action.variables?.path.endsWith('archive')}
              onClick={() => action.mutate({ path: `/${team.id}/${team.archived ? 'restore' : 'archive'}` })}
            >
              {team.archived ? 'Restore' : 'Archive'}
            </Button>
          )}
        </div>
      }
    >
      {action.isError && (
        <Alert tone="error" className="mb-4">
          {action.error.message}
        </Alert>
      )}
      {!editing ? (
        <>
          <ul className="flex flex-wrap gap-2 text-sm">
            {team.members.length === 0 && <li className="text-ink-soft">Nobody yet.</li>}
            {team.members.map((m) => (
              <li key={m.userId} className="rounded-full border border-line px-3 py-1">
                {m.fullName} <span className="text-ink-soft">· {roleLabel(m.role)}</span>{' '}
                {m.away && <Badge tone="wait">Away</Badge>}
              </li>
            ))}
          </ul>
          <p className="mt-3 text-sm text-ink-soft">{ASSIGNMENT[team.assignmentMode]}</p>
        </>
      ) : (
        <div className="grid gap-6">
          <SelectField
            label="New tickets"
            hint={ASSIGNMENT[team.assignmentMode]}
            className="sm:w-1/2"
            value={team.assignmentMode}
            disabled={action.isPending}
            onChange={(e) =>
              action.mutate({ path: `/${team.id}/assignment`, method: 'PUT', body: { mode: e.target.value } })
            }
          >
            <option value="MANUAL">Leave unassigned</option>
            <option value="ROUND_ROBIN">Take turns (round robin)</option>
            <option value="FEWEST_OPEN">Fewest open tickets</option>
          </SelectField>
          {can(me, 'ASSIGN_TICKETS') && <TeamAvailability team={team} />}
          <form
            noValidate
            className="grid gap-4 sm:grid-cols-[minmax(0,1fr)_minmax(0,2fr)_auto] sm:items-end"
            onSubmit={(e) => {
              e.preventDefault()
              action.mutate({ path: `/${team.id}`, method: 'PUT', body: details })
            }}
          >
            <TextField
              label="Name"
              value={details.name}
              maxLength={80}
              onChange={(e) => setDetails({ ...details, name: e.target.value })}
            />
            <TextField
              label="Description (optional)"
              value={details.description}
              maxLength={500}
              onChange={(e) => setDetails({ ...details, description: e.target.value })}
            />
            <Button type="submit" variant="secondary">
              Save
            </Button>
          </form>
          <fieldset>
            <legend className="mb-2 text-sm font-medium">Members</legend>
            <p className="mb-3 text-sm text-ink-soft">Admins, team leads and agents. Analysts don’t work tickets.</p>
            <div className="grid gap-2 sm:grid-cols-2">
              {people.map((p) => (
                <label key={p.userId} className="flex items-center gap-2 text-sm">
                  <input
                    type="checkbox"
                    className="size-4 accent-[var(--brand)]"
                    checked={chosen.has(p.userId)}
                    onChange={(e) => {
                      const next = new Set(chosen)
                      if (e.target.checked) next.add(p.userId)
                      else next.delete(p.userId)
                      setChosen(next)
                    }}
                  />
                  {p.fullName} <span className="text-ink-soft">· {roleLabel(p.role)}</span>
                </label>
              ))}
            </div>
            <Button
              className="mt-4"
              loading={action.isPending && action.variables?.path.endsWith('/members')}
              onClick={() =>
                action.mutate({ path: `/${team.id}/members`, method: 'PUT', body: { userIds: [...chosen] } })
              }
            >
              Save members
            </Button>
          </fieldset>
        </div>
      )}
    </Card>
  )
}

/** For when someone can't mark themselves away, such as when they're ill. */
function TeamAvailability({ team }) {
  const queryClient = useQueryClient()
  const save = useMutation({
    mutationFn: ({ userId, away }) => api(`/api/v1/staff/${userId}/availability`, { method: 'PUT', body: { away } }),
    onSuccess: () => {
      for (const key of ['teams', 'staff', 'availability']) queryClient.invalidateQueries({ queryKey: [key] })
      queryClient.invalidateQueries({ queryKey: ['tickets', 'queues'] })
    },
  })
  if (team.members.length === 0) return null
  return (
    <fieldset>
      <legend className="mb-2 text-sm font-medium">Available for new tickets</legend>
      {save.isError && (
        <Alert tone="error" className="mb-3">
          {save.error.message}
        </Alert>
      )}
      <div className="grid gap-2 sm:grid-cols-2">
        {team.members.map((m) => (
          <label key={m.userId} className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              className="size-4 accent-[var(--brand)]"
              checked={!m.away}
              disabled={save.isPending}
              onChange={(e) => save.mutate({ userId: m.userId, away: !e.target.checked })}
            />
            {m.fullName} is available
          </label>
        ))}
      </div>
    </fieldset>
  )
}
