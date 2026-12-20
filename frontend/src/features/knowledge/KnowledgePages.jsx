import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { BookOpen } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'

import { BackLink, NewLink, SearchBox } from '../../components/lists.jsx'
import {
  Alert,
  Badge,
  Button,
  Card,
  EmptyState,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { ArticleBody } from './ArticleBody.jsx'

export const ARTICLE_STATES = {
  DRAFT: { label: 'Draft', tone: 'neutral' },
  PUBLISHED: { label: 'Published', tone: 'good' },
  CHANGED: { label: 'Published, with unpublished edits', tone: 'wait' },
}

/** Every article, drafts included, for the people who write them. */
export function KnowledgePage() {
  const [query, setQuery] = useState('')
  const search = useDeferredValue(query.trim())
  const articles = useQuery({
    queryKey: ['articles', 'list', search],
    queryFn: () => api(`/api/v1/articles?${new URLSearchParams({ q: search })}`),
    placeholderData: keepPreviousData,
  })
  return (
    <>
      <PageHeader
        title="Knowledge base"
        description="Help articles for customers. They see only what a team lead has published."
        actions={articles.data?.canWrite && <NewLink to="/knowledge/new">New article</NewLink>}
      />
      <Card>
        <SearchBox label="Search articles" placeholder="Title or text" value={query} onChange={setQuery} />
        {articles.isPending && <InlineLoader />}
        {articles.isError && <Alert tone="error">{articles.error.message}</Alert>}
        {articles.data?.items.length === 0 && (
          <EmptyState icon={BookOpen} title={search ? 'No articles match' : 'No articles yet'}>
            {search ? 'Try another word.' : 'Write down the answers you give most often.'}
          </EmptyState>
        )}
        {articles.data?.items.length > 0 && (
          <ul className="mt-4 -mb-1 divide-y divide-line">
            {articles.data.items.map((a) => (
              <li key={a.id} className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2 py-3 text-sm">
                <span className="min-w-0">
                  <Link to={`/knowledge/${a.id}`} className="font-medium text-brand underline">
                    {a.title}
                  </Link>
                  <span className="block text-ink-soft">
                    {a.category ? `${a.category} · ` : ''}
                    {a.updatedBy}, {formatDateTime(a.updatedAt)}
                    {a.helpful + a.notHelpful > 0 && ` · helped ${a.helpful} of ${a.helpful + a.notHelpful}`}
                  </span>
                </span>
                <Badge tone={ARTICLE_STATES[a.state].tone}>{ARTICLE_STATES[a.state].label}</Badge>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </>
  )
}

export function NewArticlePage() {
  const navigate = useNavigate()
  return (
    <>
      <BackLink to="/knowledge">Knowledge base</BackLink>
      <PageHeader
        title="New article"
        description="It starts as a draft. Customers can’t see it until it’s published."
      />
      <Editor
        article={{ title: '', body: '', categoryId: null }}
        onSaved={(a) => navigate(`/knowledge/${a.id}`, { replace: true })}
      />
    </>
  )
}

export function ArticlePage() {
  const { id } = useParams()
  const article = useQuery({ queryKey: ['articles', 'one', id], queryFn: () => api(`/api/v1/articles/${id}`) })
  return (
    <>
      <BackLink to="/knowledge">Knowledge base</BackLink>
      {article.isPending ? (
        <InlineLoader />
      ) : article.isError ? (
        <>
          <PageHeader title="Article" />
          <Alert tone="error">
            {article.error.status === 404 ? 'This article doesn’t exist.' : article.error.message}
          </Alert>
        </>
      ) : (
        <Detail key={id} a={article.data} />
      )}
    </>
  )
}

function Detail({ a }) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [editing, setEditing] = useState(false)
  const act = useMutation({
    mutationFn: ({ path = '', method = 'POST' }) =>
      api(`/api/v1/articles/${a.id}${path}`, {
        method,
        body: method === 'DELETE' ? undefined : { version: a.version },
      }),
    onSuccess: (result) => {
      queryClient.invalidateQueries({ queryKey: ['articles', 'list'] })
      if (result) queryClient.setQueryData(['articles', 'one', a.id], result)
      else navigate('/knowledge')
    },
  })
  const state = ARTICLE_STATES[a.state]
  const live = a.state !== 'DRAFT'
  return (
    <>
      <PageHeader
        title={a.title}
        description={
          <span className="inline-flex flex-wrap items-center gap-2">
            <Badge tone={state.tone}>{state.label}</Badge>
            <span>
              {a.category ? `${a.category} · ` : ''}last edited by {a.updatedBy}, {formatDateTime(a.updatedAt)}
            </span>
          </span>
        }
        actions={
          !editing && (
            <div className="flex flex-wrap gap-2">
              {a.canEdit && (
                <Button variant="secondary" onClick={() => setEditing(true)}>
                  Edit
                </Button>
              )}
              {a.canPublish && a.state !== 'PUBLISHED' && (
                <Button loading={act.isPending} onClick={() => act.mutate({ path: '/publish' })}>
                  {live ? 'Publish the edits' : 'Publish'}
                </Button>
              )}
              {a.canPublish && live && (
                <Button variant="secondary" disabled={act.isPending} onClick={() => act.mutate({ path: '/unpublish' })}>
                  Take down
                </Button>
              )}
              {a.canDelete && (
                <Button variant="danger" disabled={act.isPending} onClick={() => act.mutate({ method: 'DELETE' })}>
                  Delete draft
                </Button>
              )}
            </div>
          )
        }
      />
      {act.isError && (
        <Alert tone="error" className="mb-6">
          {act.error.message}
        </Alert>
      )}
      {!editing && a.state === 'CHANGED' && (
        <Alert className="mb-6">This is the edited version. Customers still see the one published before.</Alert>
      )}
      {!editing && a.state === 'DRAFT' && a.canEdit && !a.canPublish && (
        <Alert className="mb-6">A team lead or admin publishes it when it’s ready.</Alert>
      )}
      {editing ? (
        <Editor article={a} onSaved={() => setEditing(false)} onCancel={() => setEditing(false)} />
      ) : (
        <div className="space-y-6">
          <Card>
            <ArticleBody text={a.body} />
          </Card>
          {a.versions.length > 0 && (
            <Card
              title="Published versions"
              description={
                a.helpful + a.notHelpful === 0
                  ? 'No customer has said yet whether it helped.'
                  : `It helped ${a.helpful} of the ${a.helpful + a.notHelpful} ${a.helpful + a.notHelpful === 1 ? 'customer' : 'customers'} who answered.`
              }
            >
              <ol className="-my-1 divide-y divide-line text-sm">
                {a.versions.map((v) => (
                  <li key={v.number} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5">
                    <span>
                      Version {v.number}: {v.title} {v.live && <Badge tone="good">Live</Badge>}
                    </span>
                    <span className="text-ink-soft">
                      {v.publishedBy}, <time dateTime={v.publishedAt}>{formatDateTime(v.publishedAt)}</time>
                    </span>
                  </li>
                ))}
              </ol>
            </Card>
          )}
        </div>
      )}
    </>
  )
}

function Editor({ article, onSaved, onCancel }) {
  const queryClient = useQueryClient()
  const categories = useQuery({ queryKey: ['categories'], queryFn: () => api('/api/v1/categories') })
  const [form, setForm] = useState({
    title: article.title,
    body: article.body,
    categoryId: article.categoryId ?? '',
  })
  const [preview, setPreview] = useState(false)
  const save = useMutation({
    mutationFn: () =>
      api(article.id ? `/api/v1/articles/${article.id}` : '/api/v1/articles', {
        method: article.id ? 'PUT' : 'POST',
        body: { ...form, categoryId: form.categoryId || null, version: article.version },
      }),
    onSuccess: (result) => {
      queryClient.setQueryData(['articles', 'one', result.id], result)
      queryClient.invalidateQueries({ queryKey: ['articles', 'list'] })
      onSaved(result)
    },
  })
  const fieldError = (field) =>
    save.error instanceof ApiError ? save.error.fieldErrors.find((f) => f.field === field)?.message : undefined
  const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }))
  return (
    <Card>
      <form
        noValidate
        className="space-y-4"
        onSubmit={(e) => {
          e.preventDefault()
          save.mutate()
        }}
      >
        {save.isError && !save.error.fieldErrors?.length && <Alert tone="error">{save.error.message}</Alert>}
        <TextField
          label="Title"
          hint="Use the words a customer would: “Refund a class pass”."
          value={form.title}
          maxLength={150}
          error={fieldError('title')}
          onChange={set('title')}
        />
        <SelectField
          label="Category (optional)"
          value={form.categoryId}
          error={fieldError('categoryId')}
          onChange={set('categoryId')}
        >
          <option value="">None</option>
          {(categories.data?.categories ?? [])
            .filter((c) => !c.archived || c.id === article.categoryId)
            .map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
        </SelectField>
        <TextAreaField
          label="Article"
          hint="Start a line with ## for a heading, - for a list or 1. for steps. Write **bold** and [link text](https://…)."
          rows={16}
          value={form.body}
          maxLength={50000}
          error={fieldError('body')}
          onChange={set('body')}
        />
        {preview && (
          <section aria-label="Preview" className="rounded-lg border border-line bg-ground px-5 py-4">
            <ArticleBody text={form.body} />
          </section>
        )}
        <div className="flex flex-wrap gap-2">
          <Button type="submit" loading={save.isPending}>
            Save draft
          </Button>
          <Button variant="secondary" aria-pressed={preview} onClick={() => setPreview(!preview)}>
            {preview ? 'Hide preview' : 'Preview'}
          </Button>
          {onCancel && (
            <Button variant="secondary" onClick={onCancel}>
              Cancel
            </Button>
          )}
        </div>
      </form>
    </Card>
  )
}
