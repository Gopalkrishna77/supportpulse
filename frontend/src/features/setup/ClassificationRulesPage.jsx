import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'

import {
  Alert,
  Badge,
  Button,
  Card,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { PRIORITIES } from '../tickets/labels.js'

/** "category Billing, High priority and #refund". */
export function describeSuggestion(rule) {
  const parts = []
  if (rule.category) parts.push(`category ${rule.category}`)
  if (rule.priority) parts.push(`${PRIORITIES[rule.priority].label} priority`)
  parts.push(...rule.tags.map((t) => `#${t}`))
  return parts.length <= 1 ? (parts[0] ?? '') : `${parts.slice(0, -1).join(', ')} and ${parts.at(-1)}`
}

const EMPTY = { name: '', words: [], categoryId: null, priority: null, tags: [], active: true }

/** Words to look for in new tickets, and what to suggest when they appear. */
export function ClassificationRulesPage() {
  const rules = useQuery({ queryKey: ['classification-rules'], queryFn: () => api('/api/v1/classification-rules') })
  const [editing, setEditing] = useState(null)
  const done = () => setEditing(null)
  return (
    <>
      <PageHeader
        title="Classification rules"
        description="When a ticket contains certain words, suggest its category, priority and tags. Nothing changes until an agent accepts."
        actions={
          rules.data?.canEdit && editing === null && <Button onClick={() => setEditing('new')}>Add a rule</Button>
        }
      />
      {rules.isPending && <InlineLoader />}
      {rules.isError && <Alert tone="error">{rules.error.message}</Alert>}
      {editing === 'new' && (
        <Card title="New rule" className="mb-6">
          <RuleForm rule={EMPTY} onDone={done} />
        </Card>
      )}
      {rules.data && (
        <Card
          title="Rules"
          description="If several match, the first one with a category decides it, the highest priority wins and the tags add up."
        >
          {rules.data.rules.length === 0 ? (
            <p className="text-sm text-ink-soft">No rules yet.</p>
          ) : (
            <ul className="-my-1 divide-y divide-line">
              {rules.data.rules.map((r) =>
                editing === r.id ? (
                  <li key={r.id} className="py-3">
                    <RuleForm rule={r} onDone={done} />
                  </li>
                ) : (
                  <li key={r.id} className="flex flex-wrap items-start justify-between gap-3 py-3 text-sm">
                    <span className="min-w-0 flex-1">
                      <span className="font-medium">{r.name}</span> {!r.active && <Badge>Off</Badge>}
                      <span className="block text-ink-soft">
                        {r.words.map((w) => `“${w}”`).join(', ')}: suggest {describeSuggestion(r)}.
                      </span>
                    </span>
                    {rules.data.canEdit && (
                      <Button variant="secondary" aria-label={`Edit ${r.name}`} onClick={() => setEditing(r.id)}>
                        Edit
                      </Button>
                    )}
                  </li>
                ),
              )}
            </ul>
          )}
        </Card>
      )}
    </>
  )
}

function RuleForm({ rule, onDone }) {
  const queryClient = useQueryClient()
  const categories = useQuery({ queryKey: ['categories'], queryFn: () => api('/api/v1/categories') })
  const [form, setForm] = useState({
    name: rule.name,
    words: rule.words.join('\n'),
    categoryId: rule.categoryId ?? '',
    priority: rule.priority ?? '',
    tags: rule.tags.join(', '),
    active: rule.active,
  })
  const save = useMutation({
    mutationFn: ({ method, body }) =>
      api(`/api/v1/classification-rules${rule.id ? `/${rule.id}` : ''}`, { method, body }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['classification-rules'] })
      queryClient.invalidateQueries({ queryKey: ['tickets', 'suggestions'] })
      onDone()
    },
  })
  const fieldError = (field) =>
    save.error instanceof ApiError ? save.error.fieldErrors.find((f) => f.field === field)?.message : undefined
  const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }))
  const list = (text, by) =>
    text
      .split(by)
      .map((s) => s.trim())
      .filter(Boolean)

  return (
    <form
      noValidate
      className="space-y-4 text-sm"
      onSubmit={(e) => {
        e.preventDefault()
        save.mutate({
          method: rule.id ? 'PUT' : 'POST',
          body: {
            name: form.name,
            words: list(form.words, '\n'),
            categoryId: form.categoryId || null,
            priority: form.priority || null,
            tags: list(form.tags, ','),
            active: form.active,
          },
        })
      }}
    >
      {save.isError && !save.error.fieldErrors?.length && <Alert tone="error">{save.error.message}</Alert>}
      <TextField label="Name" value={form.name} maxLength={80} error={fieldError('name')} onChange={set('name')} />
      <TextAreaField
        label="Words or phrases to look for"
        hint="One per line. Any one of them is enough. End with * for any ending: import* also finds “importing”."
        rows={4}
        value={form.words}
        error={fieldError('words')}
        onChange={set('words')}
      />
      <fieldset className="grid gap-4 sm:grid-cols-3">
        <legend className="mb-2 font-medium">Suggest</legend>
        <SelectField
          label="Category"
          value={form.categoryId}
          error={fieldError('categoryId')}
          onChange={set('categoryId')}
        >
          <option value="">No category</option>
          {(categories.data?.categories ?? [])
            .filter((c) => !c.archived || c.id === rule.categoryId)
            .map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
        </SelectField>
        <SelectField label="Priority" value={form.priority} error={fieldError('priority')} onChange={set('priority')}>
          <option value="">No priority</option>
          {Object.entries(PRIORITIES).map(([value, p]) => (
            <option key={value} value={value}>
              {p.label}
            </option>
          ))}
        </SelectField>
        <TextField label="Tags, with commas" value={form.tags} error={fieldError('tags')} onChange={set('tags')} />
      </fieldset>
      <label className="flex items-center gap-2">
        <input
          type="checkbox"
          checked={form.active}
          onChange={(e) => setForm((f) => ({ ...f, active: e.target.checked }))}
        />
        Rule is on
      </label>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" loading={save.isPending}>
          {rule.id ? 'Save rule' : 'Add rule'}
        </Button>
        <Button variant="secondary" onClick={onDone}>
          Cancel
        </Button>
        {rule.id && (
          <Button
            variant="danger"
            className="ml-auto"
            disabled={save.isPending}
            onClick={() => save.mutate({ method: 'DELETE' })}
          >
            Delete rule
          </Button>
        )}
      </div>
    </form>
  )
}
