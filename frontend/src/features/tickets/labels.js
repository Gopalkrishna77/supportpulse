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
  ['AT_RISK', 'SLA at risk', 'atRisk'],
  ['AWAY', 'Assignee away', 'away'],
  ['DONE', 'Resolved and closed'],
  ['ALL', 'All'],
]

export const STATUS_HELP = {
  PENDING: 'Waiting on the customer.',
  ESCALATED: 'Needs a team lead or a specialist.',
  RESOLVED: 'Closes itself after 5 days without a reply.',
}

/** A timer's state, as words and a badge tone. Colour is never the only signal. */
export const SLA_STATES = {
  RUNNING: { label: 'On track', tone: 'neutral' },
  PAUSED: { label: 'Paused', tone: 'neutral' },
  WARNING: { label: 'Due soon', tone: 'wait' },
  BREACHED: { label: 'Overdue', tone: 'bad' },
  MET: { label: 'Met', tone: 'good' },
  MISSED: { label: 'Missed', tone: 'bad' },
}

export const TIMERS = { FIRST_RESPONSE: 'First response', RESOLUTION: 'Resolution' }

/** "1 h 30 m", "45 m". */
export function formatMinutes(minutes) {
  const m = Math.round(minutes)
  const h = Math.floor(m / 60)
  const rest = m % 60
  if (h === 0) return `${rest} m`
  return rest === 0 ? `${h} h` : `${h} h ${rest} m`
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
    case 'SLA_WARNING':
      return `warned that the ${(TIMERS[to] ?? to).toLowerCase()} target is nearly due`
    case 'SLA_BREACHED':
      return `recorded that the ${(TIMERS[to] ?? to).toLowerCase()} target was missed`
    case 'RULE':
      return `applied the escalation rule “${to}”`
    default:
      return kind.toLowerCase()
  }
}
