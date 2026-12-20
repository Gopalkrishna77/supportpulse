import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '../../lib/api.js'

/** The signed-in person's own switch. Away means new tickets go to someone else. */
export function AvailabilityToggle() {
  const queryClient = useQueryClient()
  const mine = useQuery({ queryKey: ['availability'], queryFn: () => api('/api/v1/me/availability') })
  const save = useMutation({
    mutationFn: (away) => api('/api/v1/me/availability', { method: 'PUT', body: { away } }),
    onSuccess: (data) => {
      queryClient.setQueryData(['availability'], data)
      queryClient.invalidateQueries({ queryKey: ['teams'] })
      queryClient.invalidateQueries({ queryKey: ['staff'] })
      queryClient.invalidateQueries({ queryKey: ['tickets', 'queues'] })
    },
  })
  if (!mine.data) return null
  return (
    <div className="mt-3 text-sm">
      <label className="flex cursor-pointer items-center gap-2">
        <input
          type="checkbox"
          className="size-4 accent-[var(--brand)]"
          checked={!mine.data.away}
          disabled={save.isPending}
          onChange={(e) => save.mutate(!e.target.checked)}
        />
        Available for new tickets
      </label>
      {mine.data.away && <p className="mt-1 text-ink-soft">You’re away: new tickets pass you by. Yours stay yours.</p>}
      {save.isError && (
        <p role="alert" className="mt-1 text-bad">
          {save.error.message}
        </p>
      )}
    </div>
  )
}
