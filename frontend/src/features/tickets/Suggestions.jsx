import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'

import { Alert, Button, Card } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { PRIORITIES } from './labels.js'

/** What the classification rules suggest for this ticket. The agent picks which parts to accept. */
export function SuggestionsCard({ t }) {
  const suggestions = useQuery({
    queryKey: ['tickets', 'suggestions', t.id, t.version],
    queryFn: () => api(`/api/v1/tickets/${t.id}/suggestions`),
    enabled: t.canWork,
  })
  const s = suggestions.data
  if (!s || s.why.length === 0) return null
  const parts = [
    s.category && ['category', `Category: ${s.category.name}`],
    s.team && ['team', `Move to ${s.team.name}`],
    s.priority && ['priority', `Priority: ${PRIORITIES[s.priority].label}`],
    s.tags.length > 0 && ['tags', `Add ${s.tags.map((g) => `#${g}`).join(' ')}`],
  ].filter(Boolean)
  return <Choices key={`${t.id}-${parts.map(([, label]) => label).join()}`} t={t} parts={parts} why={s.why} />
}

function Choices({ t, parts, why }) {
  const queryClient = useQueryClient()
  const [chosen, setChosen] = useState(() => new Set(parts.map(([part]) => part)))
  const decide = useMutation({
    mutationFn: (accept) =>
      api(`/api/v1/tickets/${t.id}/suggestions`, { method: 'POST', body: { version: t.version, accept } }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['tickets'] }),
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) queryClient.invalidateQueries({ queryKey: ['tickets'] })
    },
  })
  return (
    <Card title="Suggestions">
      {decide.isError && (
        <Alert tone="error" className="mb-3">
          {decide.error.message}
        </Alert>
      )}
      <fieldset className="space-y-2 text-sm">
        <legend className="sr-only">Accept</legend>
        {parts.map(([part, label]) => (
          <label key={part} className="flex items-center gap-2">
            <input
              type="checkbox"
              className="size-4 accent-[var(--brand)]"
              checked={chosen.has(part)}
              onChange={(e) => {
                const next = new Set(chosen)
                if (e.target.checked) next.add(part)
                else next.delete(part)
                setChosen(next)
              }}
            />
            {label}
          </label>
        ))}
      </fieldset>
      <p className="mt-3 text-sm text-ink-soft">
        {why.map((w) => `${w.rule}: found ${w.words.map((x) => `“${x}”`).join(', ')}`).join('. ')}.
      </p>
      <div className="mt-3 flex flex-wrap gap-2">
        <Button
          disabled={chosen.size === 0}
          loading={decide.isPending}
          onClick={() => decide.mutate(parts.map(([part]) => part).filter((part) => chosen.has(part)))}
        >
          Accept
        </Button>
        <Button variant="secondary" disabled={decide.isPending} onClick={() => decide.mutate([])}>
          Dismiss
        </Button>
      </div>
    </Card>
  )
}

/** Help articles about the ticket, for putting their text in the reply. */
export function ArticlesForReply({ t, onInsert }) {
  const articles = useQuery({
    queryKey: ['tickets', 'suggested-articles', t.id],
    queryFn: () => api(`/api/v1/tickets/${t.id}/suggested-articles`),
  })
  if (!articles.data?.length) return null
  return (
    <section aria-label="Suggested articles" className="rounded-lg border border-line bg-ground px-4 py-3 text-sm">
      <p className="font-medium">Help articles that may answer this</p>
      <ul className="mt-2 space-y-2">
        {articles.data.map((a) => (
          <li key={a.id} className="flex flex-wrap items-center justify-between gap-2">
            <Link to={`/knowledge/${a.id}`} className="text-brand underline">
              {a.title}
            </Link>
            <Button variant="secondary" aria-label={`Insert ${a.title}`} onClick={() => onInsert(a.text)}>
              Insert
            </Button>
          </li>
        ))}
      </ul>
    </section>
  )
}
