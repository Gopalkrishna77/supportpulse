import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'

import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { PRIORITIES, TIMERS } from '../tickets/labels.js'
import { useTeams } from '../tickets/TicketsPage.jsx'

const FIRES_ON = { WARNING: 'is nearly due', BREACH: 'is overdue' }

/** "When the resolution target is overdue on an urgent ticket in Customer Care". */
export function describeTrigger(rule) {
  const timer = rule.timerKind ? `the ${TIMERS[rule.timerKind].toLowerCase()} target` : 'any target'
  const level = rule.onlyPriority && PRIORITIES[rule.onlyPriority].label.toLowerCase()
  const priority = level ? ` on ${/^[aeiou]/.test(level) ? 'an' : 'a'} ${level} ticket` : ''
  const team = rule.onlyTeamName ? ` in ${rule.onlyTeamName}` : ''
  return `When ${timer} ${FIRES_ON[rule.firesOn]}${priority}${team}`
}

/** "tell the team leads, mark it escalated and move it to Technical Support". */
export function describeActions(rule) {
  const parts = []
  if (rule.raisePriority) parts.push('raise the priority one step')
  if (rule.markEscalated) parts.push('mark it escalated')
  if (rule.moveToTeamName) parts.push(`move it to ${rule.moveToTeamName}`)
  if (rule.notifyTeamLeads) parts.push('tell the team leads')
  if (parts.length <= 1) return parts[0] ?? ''
  return `${parts.slice(0, -1).join(', ')} and ${parts.at(-1)}`
}

const EMPTY = {
  name: '',
  firesOn: 'BREACH',
  timerKind: '',
  onlyPriority: '',
  onlyTeamId: '',
  notifyTeamLeads: true,
  raisePriority: false,
  markEscalated: false,
  moveToTeamId: '',
  active: true,
}

/** What happens automatically when a ticket nears or misses its targets. */
export function EscalationRulesPage() {
  const rules = useQuery({ queryKey: ['escalation-rules'], queryFn: () => api('/api/v1/escalation-rules') })
  const [editing, setEditing] = useState(null)
  return (
    <>
      <PageHeader
        title="Escalation rules"
        description="Checked every minute. Each rule runs once per ticket and target, when the target is nearly due or overdue."
        actions={
          rules.data?.canEdit && editing === null && <Button onClick={() => setEditing('new')}>Add a rule</Button>
        }
      />
      {rules.isPending && <InlineLoader />}
      {rules.isError && <Alert tone="error">{rules.error.message}</Alert>}
      {editing === 'new' && (
        <Card title="New rule" className="mb-6">
          <RuleForm rule={EMPTY} onDone={() => setEditing(null)} />
        </Card>
      )}
      {rules.data && (
        <Card title="Rules">
          {rules.data.rules.length === 0 ? (
            <p className="text-sm text-ink-soft">No rules yet. Overdue tickets still show in the SLA at risk queue.</p>
          ) : (
            <ul className="-my-1 divide-y divide-line">
              {rules.data.rules.map((r) =>
                editing === r.id ? (
                  <li key={r.id} className="py-3">
                    <RuleForm
                      rule={{
                        ...r,
                        timerKind: r.timerKind ?? '',
                        onlyPriority: r.onlyPriority ?? '',
                        onlyTeamId: r.onlyTeamId ?? '',
                        moveToTeamId: r.moveToTeamId ?? '',
                      }}
                      onDone={() => setEditing(null)}
                    />
                  </li>
                ) : (
                  <li key={r.id} className="flex flex-wrap items-start justify-between gap-3 py-3 text-sm">
                    <span>
                      <span className="font-medium">{r.name}</span> {!r.active && <Badge>Off</Badge>}
                      <span className="block text-ink-soft">
                        {describeTrigger(r)}: {describeActions(r)}.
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
  const teams = useTeams()
  const activeTeams = (teams.data?.teams ?? []).filter((t) => !t.archived)
  const [form, setForm] = useState(rule)
  const save = useMutation({
    mutationFn: ({ path, method, body }) => api(`/api/v1/${path}`, { method, body }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['escalation-rules'] })
      onDone()
    },
  })
  const fieldError = (field) =>
    save.error instanceof ApiError ? save.error.fieldErrors.find((f) => f.field === field)?.message : undefined
  const set = (field) => (e) =>
    setForm((f) => ({ ...f, [field]: e.target.type === 'checkbox' ? e.target.checked : e.target.value }))

  function submit(e) {
    e.preventDefault()
    const body = {
      ...form,
      timerKind: form.timerKind || null,
      onlyPriority: form.onlyPriority || null,
      onlyTeamId: form.onlyTeamId || null,
      moveToTeamId: form.moveToTeamId || null,
    }
    save.mutate(
      rule.id
        ? { path: `escalation-rules/${rule.id}`, method: 'PUT', body }
        : { path: 'escalation-rules', method: 'POST', body },
    )
  }

  const teamOptions = activeTeams.map((t) => (
    <option key={t.id} value={t.id}>
      {t.name}
    </option>
  ))

  return (
    <form noValidate onSubmit={submit} className="space-y-4 text-sm">
      {save.isError && !save.error.fieldErrors?.length && <Alert tone="error">{save.error.message}</Alert>}
      <TextField label="Name" value={form.name} maxLength={80} error={fieldError('name')} onChange={set('name')} />
      <fieldset className="grid gap-3 sm:grid-cols-2">
        <legend className="mb-2 font-medium">When</legend>
        <SelectField label="The target" value={form.timerKind} onChange={set('timerKind')}>
          <option value="">Any target</option>
          <option value="FIRST_RESPONSE">First response</option>
          <option value="RESOLUTION">Resolution</option>
        </SelectField>
        <SelectField label="Is" value={form.firesOn} onChange={set('firesOn')}>
          <option value="WARNING">Nearly due</option>
          <option value="BREACH">Overdue</option>
        </SelectField>
        <SelectField label="Only for priority" value={form.onlyPriority} onChange={set('onlyPriority')}>
          <option value="">Any priority</option>
          {Object.entries(PRIORITIES).map(([value, p]) => (
            <option key={value} value={value}>
              {p.label}
            </option>
          ))}
        </SelectField>
        <SelectField
          label="Only in team"
          value={form.onlyTeamId}
          error={fieldError('onlyTeamId')}
          onChange={set('onlyTeamId')}
        >
          <option value="">Any team</option>
          {teamOptions}
        </SelectField>
      </fieldset>
      <fieldset>
        <legend className="mb-2 font-medium">Then</legend>
        <div className="space-y-2">
          <Check label="Tell the team’s leads" checked={form.notifyTeamLeads} onChange={set('notifyTeamLeads')} />
          <Check
            label="Raise the priority one step (targets stay as they were)"
            checked={form.raisePriority}
            onChange={set('raisePriority')}
          />
          <Check label="Mark the ticket escalated" checked={form.markEscalated} onChange={set('markEscalated')} />
        </div>
        <SelectField
          className="mt-3 sm:w-1/2"
          label="Move it to"
          value={form.moveToTeamId}
          error={fieldError('moveToTeamId')}
          onChange={set('moveToTeamId')}
        >
          <option value="">Keep it in its team</option>
          {teamOptions}
        </SelectField>
        {fieldError('actions') && <p className="mt-2 text-bad">{fieldError('actions')}</p>}
      </fieldset>
      <Check label="Rule is on" checked={form.active} onChange={set('active')} />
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
            onClick={() => save.mutate({ path: `escalation-rules/${rule.id}`, method: 'DELETE' })}
          >
            Delete rule
          </Button>
        )}
      </div>
    </form>
  )
}

function Check({ label, checked, onChange }) {
  return (
    <label className="flex items-center gap-2">
      <input type="checkbox" checked={checked} onChange={onChange} />
      {label}
    </label>
  )
}
