import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'

import { api } from '../../lib/api.js'
import { accountData, ME_KEY } from '../auth/session.js'

/** In a demo: look at the customer portal as the sample customer, or go back to the admin. */
export function useSwitchView() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  return useMutation({
    mutationFn: async (to) => {
      await api('/api/v1/demo/switch', { method: 'POST', body: { to } })
      return api('/api/v1/auth/me')
    },
    onSuccess: (me) => {
      // Leave this side first. Reloading its data now would ask for pages the other person can't see.
      queryClient.setQueryData(ME_KEY, me)
      navigate(me.role === 'CUSTOMER' ? '/portal' : '/', { replace: true })
      setTimeout(() => queryClient.removeQueries({ ...accountData, type: 'inactive' }))
    },
  })
}
