import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { BookOpen } from 'lucide-react'
import { useDeferredValue, useEffect, useState } from 'react'
import { Link, useParams } from 'react-router'

import { SearchBox } from '../../components/lists.jsx'
import { Alert, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDate } from '../../lib/labels.js'
import { ArticleBody } from '../knowledge/ArticleBody.jsx'

/** The help centre: published articles, by category, or search results. */
export function HelpPage() {
  const [query, setQuery] = useState('')
  const search = useDeferredValue(query.trim())
  const articles = useQuery({
    queryKey: ['portal', 'articles', search],
    queryFn: () => api(`/api/v1/portal/articles?${new URLSearchParams({ q: search })}`),
    placeholderData: keepPreviousData,
  })
  const groups = new Map()
  for (const a of articles.data ?? []) {
    // Search results stay in order of relevance; the full list is grouped.
    const group = search ? 'Results' : (a.category ?? 'More')
    groups.set(group, [...(groups.get(group) ?? []), a])
  }
  return (
    <>
      <PageHeader title="Help centre" description="Answers to common questions." />
      <div className="mb-6">
        <SearchBox label="Search the help centre" placeholder="What do you need?" value={query} onChange={setQuery} />
      </div>
      {articles.isPending && <InlineLoader />}
      {articles.isError && <Alert tone="error">{articles.error.message}</Alert>}
      {articles.data?.length === 0 && (
        <Card>
          <EmptyState icon={BookOpen} title={search ? 'Nothing found' : 'No articles yet'}>
            {search ? 'Try other words, or ' : 'Need help? '}
            <Link to="/portal/new" className="text-brand underline">
              send us a request
            </Link>
            .
          </EmptyState>
        </Card>
      )}
      <div className="space-y-6">
        {[...groups]
          .sort(([a], [b]) => (a === 'More') - (b === 'More') || a.localeCompare(b))
          .map(([name, items]) => (
            <Card key={name} title={name}>
              <ul className="-my-1 divide-y divide-line">
                {items.map((a) => (
                  <li key={a.id} className="py-3">
                    <Link to={`/portal/help/${a.id}`} className="font-medium text-brand underline">
                      {a.title}
                    </Link>
                    <span className="mt-0.5 block text-sm text-ink-soft">{a.summary}</span>
                  </li>
                ))}
              </ul>
            </Card>
          ))}
      </div>
    </>
  )
}

export function HelpArticlePage() {
  const { id } = useParams()
  const article = useQuery({
    queryKey: ['portal', 'article', id],
    queryFn: () => api(`/api/v1/portal/articles/${id}`),
  })
  return (
    <>
      <Link to="/portal/help" className="mb-4 inline-block text-sm text-ink-soft underline">
        Help centre
      </Link>
      {article.isPending && <InlineLoader />}
      {article.isError && (
        <>
          <PageHeader title="Article" />
          <Alert tone="error">
            {article.error.status === 404 ? 'This article isn’t available any more.' : article.error.message}
          </Alert>
        </>
      )}
      {article.data && (
        <>
          <PageHeader
            title={article.data.title}
            description={`${article.data.category ? `${article.data.category} · ` : ''}updated ${formatDate(article.data.publishedAt)}`}
          />
          <div className="space-y-6">
            <Card>
              <ArticleBody text={article.data.body} />
            </Card>
            <Feedback key={id} a={article.data} />
          </div>
        </>
      )}
    </>
  )
}

function Feedback({ a }) {
  const queryClient = useQueryClient()
  const answer = useMutation({
    mutationFn: (helpful) => api(`/api/v1/portal/articles/${a.id}/feedback`, { method: 'PUT', body: { helpful } }),
    onSuccess: (_, helpful) => queryClient.setQueryData(['portal', 'article', a.id], { ...a, helpful }),
  })
  return (
    <Card title="Did this help?">
      {answer.isError && (
        <Alert tone="error" className="mb-3">
          {answer.error.message}
        </Alert>
      )}
      <div role="group" aria-label="Did this help?" className="flex flex-wrap gap-2">
        {[
          [true, 'Yes'],
          [false, 'No'],
        ].map(([value, label]) => (
          <Button
            key={label}
            variant={a.helpful === value ? 'primary' : 'secondary'}
            aria-pressed={a.helpful === value}
            disabled={answer.isPending}
            onClick={() => answer.mutate(value)}
          >
            {label}
          </Button>
        ))}
      </div>
      <div role="status" className="text-sm text-ink-soft">
        {a.helpful === true && <p className="mt-3">Thanks for telling us.</p>}
        {a.helpful === false && (
          <p className="mt-3">
            Sorry about that.{' '}
            <Link to="/portal/new" className="text-brand underline">
              Send us a request
            </Link>{' '}
            and we’ll help you ourselves.
          </p>
        )}
      </div>
    </Card>
  )
}

/** Articles that may already answer the request being written. Waits for a pause in typing. */
export function SuggestedArticles({ subject, description }) {
  const [asked, setAsked] = useState({ subject: '', description: '' })
  useEffect(() => {
    const timer = setTimeout(() => setAsked({ subject: subject.trim(), description: description.trim() }), 600)
    return () => clearTimeout(timer)
  }, [subject, description])
  const found = useQuery({
    queryKey: ['portal', 'suggested', asked],
    queryFn: () => api('/api/v1/portal/articles/suggest', { method: 'POST', body: asked }),
    enabled: asked.subject.length + asked.description.length >= 8,
    placeholderData: keepPreviousData,
  })
  const items = asked.subject || asked.description ? (found.data ?? []) : []
  return (
    <div role="status">
      {items.length > 0 && (
        <div className="rounded-lg border border-brand/30 bg-brand/5 px-4 py-3 text-sm">
          <p className="font-medium">These may already answer it:</p>
          <ul className="mt-2 space-y-1.5">
            {items.map((a) => (
              <li key={a.id}>
                {/* A new tab keeps what they have written. */}
                <a
                  href={`/portal/help/${a.id}`}
                  target="_blank"
                  rel="noreferrer"
                  className="font-medium text-brand underline"
                >
                  {a.title} <span className="sr-only">(opens in a new tab)</span>
                </a>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  )
}
