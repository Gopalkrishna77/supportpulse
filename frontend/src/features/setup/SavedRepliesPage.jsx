import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'

import { Alert, Badge, Button, Card, InlineLoader, PageHeader, TextAreaField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'

const PLACEHOLDERS = [
  ['{{customer.firstName}}', 'the customer’s first name'],
  ['{{customer.name}}', 'their full name'],
  ['{{company.name}}', 'their company'],
  ['{{agent.firstName}}', 'your first name'],
  ['{{ticket.number}}', 'the ticket number'],
]

/** Answers agents use often. Shared ones belong to team leads; anyone can keep their own. */
export function SavedRepliesPage() {
  const { data: me } = useMe()
  const replies = useQuery({ queryKey: ['saved-replies'], queryFn: () => api('/api/v1/saved-replies') })
  return (
    <>
      <PageHeader
        title="Saved replies"
        description="Insert them while replying. Placeholders are filled in from the ticket."
      />
      <Card title="Placeholders" className="mb-6">
        <ul className="grid gap-2 text-sm sm:grid-cols-2">
          {PLACEHOLDERS.map(([code, meaning]) => (
            <li key={code}>
              <code className="rounded bg-ground px-1.5 py-0.5 font-mono text-xs">{code}</code> {meaning}
            </li>
          ))}
        </ul>
      </Card>
      {replies.isPending && <InlineLoader />}
      {replies.isError && <Alert tone="error">{replies.error.message}</Alert>}
      {replies.data && (
        <div className="space-y-6">
          {can(me, 'WORK_TICKETS') && <ReplyForm canShare={replies.data.canShare} />}
          {replies.data.items.length === 0 && <p className="text-sm text-ink-soft">No saved replies yet.</p>}
          {replies.data.items.map((r) => (
            <ReplyCard key={r.id} reply={r} />
          ))}
        </div>
      )}
    </>
  )
}

function useSave(reply) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body) =>
      reply
        ? api(`/api/v1/saved-replies/${reply.id}`, {
            method: body === null ? 'DELETE' : 'PUT',
            body: body ?? undefined,
          })
        : api('/api/v1/saved-replies', { method: 'POST', body }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['saved-replies'] }),
  })
}

function ReplyForm({ reply, canShare, onDone }) {
  const save = useSave(reply)
  const [form, setForm] = useState({ title: reply?.title ?? '', body: reply?.body ?? '', shared: false })
  const field = (name) =>
    save.error instanceof ApiError ? save.error.fieldErrors.find((f) => f.field === name)?.message : undefined
  return (
    <Card title={reply ? `Edit “${reply.title}”` : 'New saved reply'}>
      <form
        noValidate
        className="grid gap-4"
        onSubmit={(e) => {
          e.preventDefault()
          save.mutate(form, {
            onSuccess: () => {
              if (onDone) onDone()
              else setForm({ title: '', body: '', shared: false })
            },
          })
        }}
      >
        {save.isError && !field('title') && !field('body') && <Alert tone="error">{save.error.message}</Alert>}
        <TextField
          label="Title"
          value={form.title}
          maxLength={100}
          error={field('title')}
          onChange={(e) => setForm({ ...form, title: e.target.value })}
        />
        <TextAreaField
          label="Reply"
          rows={5}
          value={form.body}
          maxLength={10000}
          error={field('body')}
          onChange={(e) => setForm({ ...form, body: e.target.value })}
        />
        {!reply && canShare && (
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              className="size-4 accent-[var(--brand)]"
              checked={form.shared}
              onChange={(e) => setForm({ ...form, shared: e.target.checked })}
            />
            Share with everyone
          </label>
        )}
        <div className="flex gap-2">
          <Button type="submit" loading={save.isPending}>
            {reply ? 'Save' : 'Add'}
          </Button>
          {onDone && (
            <Button variant="ghost" onClick={onDone}>
              Cancel
            </Button>
          )}
        </div>
      </form>
    </Card>
  )
}

function ReplyCard({ reply }) {
  const remove = useSave(reply)
  const [editing, setEditing] = useState(false)
  if (editing) return <ReplyForm reply={reply} onDone={() => setEditing(false)} />
  return (
    <Card
      title={
        <span className="inline-flex items-center gap-2">
          {reply.title} <Badge>{reply.shared ? 'Shared' : 'Yours'}</Badge>
        </span>
      }
      actions={
        reply.canEdit && (
          <div className="flex gap-2">
            <Button variant="secondary" onClick={() => setEditing(true)}>
              Edit
            </Button>
            <Button variant="secondary" loading={remove.isPending} onClick={() => remove.mutate(null)}>
              Delete
            </Button>
          </div>
        )
      }
    >
      {remove.isError && (
        <Alert tone="error" className="mb-3">
          {remove.error.message}
        </Alert>
      )}
      <p className="text-sm whitespace-pre-wrap">{reply.body}</p>
    </Card>
  )
}
