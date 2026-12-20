/** What each figure counts, in one place. docs/ANALYTICS.md says the same with examples. */
export const DEFINITIONS = {
  created: {
    name: 'Created and resolved',
    text: 'Created: tickets that arrived in the period. Resolved: tickets whose latest resolution was in the period, so a reopened ticket counts once, when it was finally resolved. Duplicates merged into another ticket are left out of every figure.',
  },
  backlog: {
    name: 'Open',
    text: 'Tickets not resolved or closed at that moment, from each ticket’s history. Includes those waiting on the customer. “Now” ignores the period.',
  },
  compliance: {
    name: 'In time',
    text: 'Of the targets that finished in the period, the share finished within the target. A target still running isn’t counted yet, even when it is overdue; those are shown as overdue under Open now. Tickets whose priority has no target aren’t counted.',
  },
  times: {
    name: 'Typical times',
    text: 'The median: half were faster, half slower. Counted in the team’s business hours, without time spent waiting on the customer. First reply runs to the first public reply, or to the resolution if there was none. Only tickets with a target are measured.',
  },
  reopened: {
    name: 'Reopened',
    text: 'Of the tickets resolved at least once in the period, the share opened again since. Recent tickets have had less time to come back.',
  },
  satisfaction: {
    name: 'Ratings',
    text: 'Ratings customers gave in the period. Only some customers rate, so a few answers can move this a lot.',
  },
}

/** "45 min", "3.5 h", or a dash when there is nothing to measure. */
export function hoursText(hours) {
  if (hours === null || hours === undefined) return '–'
  if (hours < 1) return `${Math.round(hours * 60)} min`
  return `${new Intl.NumberFormat(undefined, { maximumFractionDigits: hours < 10 ? 1 : 0 }).format(hours)} h`
}

export function percent(part, whole) {
  return whole === 0 ? '–' : `${Math.round((part / whole) * 100)}%`
}

export function shareText(part, whole, noun) {
  return whole === 0 ? `No ${noun} in this period` : `${part} of ${whole} ${noun}`
}

const toDate = (iso) => {
  const [y, m, d] = iso.split('-').map(Number)
  return new Date(y, m - 1, d)
}
const long = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', year: 'numeric' })
const short = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short' })
export const weekLabel = (iso) => long.format(toDate(iso))
export const weekShort = (iso) => short.format(toDate(iso))
