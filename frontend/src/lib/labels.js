export const ROLES = [
  { value: 'ADMIN', label: 'Admin', description: 'Everything, including the team and settings.' },
  {
    value: 'TEAM_LEAD',
    label: 'Team lead',
    description: 'Runs teams, SLA policies and assignment; publishes articles.',
  },
  { value: 'AGENT', label: 'Agent', description: 'Answers tickets and writes help articles.' },
  { value: 'ANALYST', label: 'Analyst', description: 'Read-only access to tickets, figures and history.' },
]

const OTHER_ROLES = { CUSTOMER: 'Customer' }

export function roleLabel(role) {
  return ROLES.find((r) => r.value === role)?.label ?? OTHER_ROLES[role] ?? role
}

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })
const date = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })

export function formatDateTime(iso) {
  return dateTime.format(new Date(iso))
}

export function formatDate(iso) {
  return date.format(new Date(iso))
}

/** A plain-English description of an audit event, without the actor's name. */
export function describeAuditEvent({ action, details = {} }) {
  switch (action) {
    case 'organization.created':
      return `created the organisation ${details.name}`
    case 'member.joined':
      return `joined as ${article(details.role)}`
    case 'member.invited':
      return `invited ${details.email} as ${article(details.role)}`
    case 'member.role_changed':
      return `changed ${details.member}’s role from ${roleLabel(details.from)} to ${roleLabel(details.to)}`
    case 'member.deactivated':
      return `removed ${details.member}’s access`
    case 'member.reactivated':
      return `restored ${details.member}’s access`
    case 'invitation.revoked':
      return `cancelled the invitation for ${details.email}`
    case 'organization.updated':
      return `updated the organisation’s ${listFields(details.fields)}`
    case 'organization.logo_changed':
      return 'changed the logo'
    case 'organization.logo_removed':
      return 'removed the logo'
    case 'ticket.created':
      return `created ticket ${details.number}: ${details.subject}`
    case 'ticket.assigned':
      return `assigned ${details.number} to ${details.to}${details.from ? ` (was ${details.from})` : ''}${details.rule ? ` by ${details.rule}` : ''}`
    case 'ticket.unassigned':
      return `unassigned ${details.number} from ${details.from}`
    case 'ticket.escalated':
      return `escalated ${details.number}`
    case 'ticket.merged':
      return `merged ${details.from} into ${details.into}`
    case 'saved_reply.created':
      return `added the shared reply “${details.title}”`
    case 'saved_reply.updated':
      return `changed the shared reply “${details.title}”`
    case 'saved_reply.deleted':
      return `deleted the shared reply “${details.title}”`
    case 'portal.invited':
      return `invited ${details.name} to the customer portal`
    case 'portal.removed':
      return `removed ${details.name}’s portal access`
    case 'portal.ticket_created':
      return `raised ${details.number} in the customer portal`
    case 'company.created':
      return `added the company ${details.name}`
    case 'company.updated':
      return `updated ${details.name}’s ${listFields(details.fields)}`
    case 'company.archived':
      return `archived the company ${details.name}`
    case 'company.restored':
      return `restored the company ${details.name}`
    case 'contact.created':
      return `added the contact ${details.name}`
    case 'contact.updated':
      return `updated ${details.name}’s ${listFields(details.fields)}`
    case 'contact.archived':
      return `archived the contact ${details.name}`
    case 'contact.restored':
      return `restored the contact ${details.name}`
    case 'team.created':
      return `created the team ${details.name}`
    case 'team.renamed':
      return `renamed the team ${details.from} to ${details.to}`
    case 'team.members_changed': {
      const parts = []
      if (details.added?.length) parts.push(`added ${details.added.join(', ')}`)
      if (details.removed?.length) parts.push(`removed ${details.removed.join(', ')}`)
      return `${parts.join(' and ')} ${details.added?.length ? 'to' : 'from'} ${details.team}`
    }
    case 'team.archived':
      return `archived the team ${details.name}`
    case 'team.restored':
      return `restored the team ${details.name}`
    case 'category.created':
      return `added the category ${details.name}`
    case 'category.updated':
      return `changed the category ${details.previousName}`
    case 'category.archived':
      return `archived the category ${details.name}`
    case 'category.restored':
      return `restored the category ${details.name}`
    case 'tag.deleted':
      return `deleted the tag ${details.name}`
    case 'email.ticket_created':
      return `opened ${details.number} from an email${details.followUpOf ? `, following ${details.followUpOf}` : ''}`
    case 'inbound.settings_updated':
      return `sent new email tickets to ${details.team}`
    case 'inbound.secret_changed':
      return 'replaced the incoming email secret'
    case 'member.availability_changed':
      return details.away ? `marked ${details.member} as away` : `marked ${details.member} as available`
    case 'team.assignment_changed':
      return `set ${details.team}’s new tickets to ${{ MANUAL: 'wait unassigned', ROUND_ROBIN: 'round robin', FEWEST_OPEN: 'fewest open tickets' }[details.to] ?? details.to}`
    case 'analytics.exported':
      return `exported ${details.what === 'tickets' ? 'a ticket list' : 'weekly figures'} for the last ${details.weeks} weeks`
    case 'article.created':
      return `drafted the article “${details.title}”`
    case 'article.published':
      return `published the article “${details.title}” (version ${details.number})`
    case 'article.unpublished':
      return `took down the article “${details.title}”`
    case 'article.deleted':
      return `deleted the draft “${details.title}”`
    case 'classification.rule_created':
      return `added the classification rule “${details.name}”`
    case 'classification.rule_updated':
      return `changed the classification rule “${details.name}”`
    case 'classification.rule_deleted':
      return `deleted the classification rule “${details.name}”`
    case 'sla.policy_updated':
      return details.changed && details.changed !== 'none'
        ? `changed the SLA targets for ${details.changed} priority (warning at ${details.warnPercent}%)`
        : `set the SLA warning at ${details.warnPercent}%`
    case 'sla.rule_created':
      return `added the escalation rule “${details.name}”`
    case 'sla.rule_updated':
      return details.active === false
        ? `turned off the escalation rule “${details.name}”`
        : details.active === true
          ? `turned on the escalation rule “${details.name}”`
          : `changed the escalation rule “${details.name}”`
    case 'sla.rule_deleted':
      return `deleted the escalation rule “${details.name}”`
    case 'sla.rule_applied':
      return `applied “${details.rule}” to ${details.number}: ${details.actions || 'no change'}`
    case 'calendar.created':
      return `added the business calendar ${details.name}`
    case 'calendar.updated':
      return `changed the business calendar ${details.previousName ?? details.name}`
    case 'calendar.deleted':
      return `deleted the business calendar ${details.name}`
    case 'team.calendar_changed':
      return `set ${details.team}’s business hours to ${details.to} (was ${details.from})`
    case 'auth.signed_in':
      return 'signed in'
    case 'auth.password_reset':
      return 'reset their password'
    default:
      return action
  }
}

const FIELD_LABELS = {
  displayName: 'name',
  legalName: 'legal name',
  taxNumber: 'tax number',
  addressLine1: 'address',
  addressLine2: 'address',
  postalCode: 'postal code',
  countryCode: 'country',
  defaultCurrency: 'currency',
  timeZone: 'time zone',
  ticketPrefix: 'ticket number prefix',
  emailDomain: 'email domain',
  jobTitle: 'job title',
}

function listFields(fields = []) {
  const names = [...new Set(fields.map((f) => FIELD_LABELS[f] ?? f))]
  if (names.length <= 1) return `${names[0] ?? 'details'}`
  return `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`
}

/** "9.0000" becomes "9", "2.5000" becomes "2.5". */
export function trimRate(rate) {
  return String(rate)
    .replace(/(\.\d*?)0+$/, '$1')
    .replace(/\.$/, '')
}

function article(role) {
  const label = roleLabel(role).toLowerCase()
  return `${/^[aeiou]/i.test(label) ? 'an' : 'a'} ${label}`
}
