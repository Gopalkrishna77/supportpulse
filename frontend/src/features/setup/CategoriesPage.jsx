import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'

import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { useTeams } from '../tickets/TicketsPage.jsx'

/** Categories route new tickets to a team; tags are free-form labels agents add. */
export function CategoriesPage() {
  const categories = useQuery({ queryKey: ['categories'], queryFn: () => api('/api/v1/categories') })
  const tags = useQuery({ queryKey: ['tags'], queryFn: () => api('/api/v1/tags') })
  return (
    <>
      <PageHeader
        title="Categories and tags"
        description="A category sends new tickets to its team. Tags are labels agents add to find tickets later."
      />
      {categories.isPending && <InlineLoader />}
      {categories.isError && <Alert tone="error">{categories.error.message}</Alert>}
      {categories.data && <Categories data={categories.data} />}
      {tags.data && <Tags tags={tags.data} canEdit={categories.data?.canEdit} />}
    </>
  )
}

function useCategoryAction() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ path, method = 'POST', body }) => api(`/api/v1/${path}`, { method, body }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['categories'] })
      queryClient.invalidateQueries({ queryKey: ['tags'] })
    },
  })
}

function Categories({ data }) {
  const teams = useTeams()
  const action = useCategoryAction()
  const [name, setName] = useState('')
  const [teamId, setTeamId] = useState('')
  const activeTeams = (teams.data?.teams ?? []).filter((t) => !t.archived)
  const fieldError = action.error instanceof ApiError ? action.error.fieldErrors[0]?.message : null

  return (
    <Card title="Categories" className="mb-6">
      {action.isError && !fieldError && (
        <Alert tone="error" className="mb-4">
          {action.error.message}
        </Alert>
      )}
      <ul className="-my-1 divide-y divide-line">
        {data.categories.map((c) => (
          <li key={c.id} className="flex flex-wrap items-center justify-between gap-3 py-2.5 text-sm">
            <span>
              <span className="font-medium">{c.name}</span> {c.archived && <Badge>Archived</Badge>}
              <span className="block text-ink-soft">
                {c.teamName ? `Goes to ${c.teamName}` : 'No team'} · {c.openTickets} open{' '}
                {c.openTickets === 1 ? 'ticket' : 'tickets'}
              </span>
            </span>
            {data.canEdit && (
              <span className="flex flex-wrap items-end gap-2">
                {!c.archived && (
                  <SelectField
                    label={`Team for ${c.name}`}
                    value={c.teamId ?? ''}
                    onChange={(e) =>
                      action.mutate({
                        path: `categories/${c.id}`,
                        method: 'PUT',
                        body: { name: c.name, teamId: e.target.value || null },
                      })
                    }
                  >
                    <option value="">No team</option>
                    {activeTeams.map((t) => (
                      <option key={t.id} value={t.id}>
                        {t.name}
                      </option>
                    ))}
                  </SelectField>
                )}
                <Button
                  variant="secondary"
                  onClick={() => action.mutate({ path: `categories/${c.id}/${c.archived ? 'restore' : 'archive'}` })}
                >
                  {c.archived ? 'Restore' : 'Archive'}
                </Button>
              </span>
            )}
          </li>
        ))}
      </ul>
      {data.canEdit && (
        <form
          noValidate
          className="mt-4 grid gap-3 border-t border-line pt-4 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_auto] sm:items-end"
          onSubmit={(e) => {
            e.preventDefault()
            action.mutate(
              { path: 'categories', body: { name, teamId: teamId || null } },
              {
                onSuccess: () => {
                  setName('')
                  setTeamId('')
                },
              },
            )
          }}
        >
          <TextField
            label="New category"
            value={name}
            maxLength={60}
            error={fieldError ?? undefined}
            onChange={(e) => setName(e.target.value)}
          />
          <SelectField label="Goes to" value={teamId} onChange={(e) => setTeamId(e.target.value)}>
            <option value="">No team</option>
            {activeTeams.map((t) => (
              <option key={t.id} value={t.id}>
                {t.name}
              </option>
            ))}
          </SelectField>
          <Button type="submit" loading={action.isPending}>
            Add
          </Button>
        </form>
      )}
    </Card>
  )
}

function Tags({ tags, canEdit }) {
  const action = useCategoryAction()
  return (
    <Card title="Tags" description="Agents add tags on tickets. Only tags no ticket uses can be deleted.">
      {action.isError && (
        <Alert tone="error" className="mb-4">
          {action.error.message}
        </Alert>
      )}
      {tags.length === 0 ? (
        <p className="text-sm text-ink-soft">No tags yet.</p>
      ) : (
        <ul className="flex flex-wrap gap-2 text-sm">
          {tags.map((g) => (
            <li key={g.id} className="inline-flex items-center gap-2 rounded-full border border-line px-3 py-1">
              #{g.name} <span className="text-ink-soft tabular-nums">{g.tickets}</span>
              {canEdit && g.tickets === 0 && (
                <button
                  type="button"
                  className="cursor-pointer text-bad underline"
                  aria-label={`Delete #${g.name}`}
                  onClick={() => action.mutate({ path: `tags/${g.id}`, method: 'DELETE' })}
                >
                  Delete
                </button>
              )}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}
