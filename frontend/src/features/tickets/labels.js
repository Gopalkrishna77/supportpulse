export const STATUSES = {
  NEW: { label: 'New', tone: 'wait' },
  OPEN: { label: 'Open', tone: 'neutral' },
  PENDING: { label: 'Pending', tone: 'neutral' },
  ESCALATED: { label: 'Escalated', tone: 'bad' },
  RESOLVED: { label: 'Resolved', tone: 'good' },
  CLOSED: { label: 'Closed', tone: 'neutral' },
}

export const PRIORITIES = {
  LOW: { label: 'Low', tone: 'neutral' },
  NORMAL: { label: 'Normal', tone: 'neutral' },
  HIGH: { label: 'High', tone: 'wait' },
  URGENT: { label: 'Urgent', tone: 'bad' },
}

export const QUEUES = [
  ['MINE', 'Mine', 'mine'],
  ['UNASSIGNED', 'Unassigned', 'unassigned'],
  ['MY_TEAMS', 'My teams', 'myTeams'],
  ['OPEN', 'All open', 'open'],
  ['DONE', 'Resolved and closed'],
  ['ALL', 'All'],
]

export const STATUS_HELP = {
  PENDING: 'Waiting on the customer.',
  ESCALATED: 'Needs a team lead or a specialist.',
  RESOLVED: 'Closes itself after 5 days without a reply.',
}

/** One line of a ticket's history, without the actor's name. */
export function describeEvent({ kind, from, to }) {
  const status = (s) => STATUSES[s]?.label ?? s
  const priority = (p) => PRIORITIES[p]?.label ?? p
  switch (kind) {
    case 'CREATED':
      return 'created the ticket'
    case 'STATUS':
      return `changed the status from ${status(from)} to ${status(to)}`
    case 'PRIORITY':
      return `changed the priority from ${priority(from)} to ${priority(to)}`
    case 'ASSIGNEE':
      if (!to) return `unassigned ${from}`
      return from ? `reassigned it from ${from} to ${to}` : `assigned it to ${to}`
    case 'TEAM':
      return from ? `moved it from ${from} to ${to}` : `put it in ${to}`
    case 'CATEGORY':
      return from ? `changed the category from ${from} to ${to}` : `set the category to ${to}`
    case 'TAGS':
      return to ? `set the tags to ${to}` : 'removed all tags'
    case 'MERGED_INTO':
      return `merged it into ${to}`
    case 'MERGED_FROM':
      return `merged ${to} into it`
    case 'SUBJECT':
      return `changed the subject to “${to}”`
    default:
      return kind.toLowerCase()
  }
}
