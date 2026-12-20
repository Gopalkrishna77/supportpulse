import { useMutation } from '@tanstack/react-query'
import { useNavigate } from 'react-router'

import { api } from '../../lib/api.js'
import { useApplySignIn } from '../auth/session.js'

/** In a demo: look at the customer portal as the sample customer, or go back to the admin. */
export function useSwitchView() {
  const applySignIn = useApplySignIn()
  const navigate = useNavigate()
  return useMutation({
    mutationFn: async (to) => {
      await api('/api/v1/demo/switch', { method: 'POST', body: { to } })
      return api('/api/v1/auth/me')
    },
    onSuccess: (me) => {
      applySignIn(me)
      navigate(me.role === 'CUSTOMER' ? '/portal' : '/', { replace: true })
    },
  })
}
