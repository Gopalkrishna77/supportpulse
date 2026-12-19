# SupportPulse: Product Requirements

Status: **draft for approval** · 19 December 2026 · Source: [SPEC.md](SPEC.md)

## 1. What it is

SupportPulse is a help desk for software companies and service businesses. Customers raise tickets by email or through a customer portal; agents answer them in teams, with internal notes kept apart from what the customer sees. Every ticket runs against service-level targets measured in the team's business hours, and the app explains exactly how each timer was worked out. Team leads see backlog, response times, SLA compliance and satisfaction, with each figure defined.

**Who it is for:** a support team of 3 to 50 people at a small or mid-sized company.

**Demo story:** *Cloudharbor* (fictional), a company selling online booking software to clinics, gyms and salons in several countries. It has two support teams: **Customer Care** in London and **Technical Support** in Toronto, each with its own working hours and public holidays. Six months of tickets, replies, ratings and knowledge base articles make the dashboards meaningful. All names are invented.

## 2. Scope

### Version 1: what we build now

| Area | Included |
|---|---|
| Tickets | Number (CH-1042), subject, description, requester, customer company, category, priority, tags, status; assignment and reassignment; merge duplicates; full event history |
| Conversation | Public replies and internal notes, kept apart in every query and notification; attachments; saved replies with placeholders; delivery status of each email |
| Customer portal | Customers sign in, create tickets, see only their own, reply, attach files and rate the answer |
| SLA | Business calendars (working hours, time zone, holidays), targets for first response and resolution per priority, pausing while waiting on the customer, warnings, breaches and escalation rules; a written breakdown of every timer |
| Email | Outbound email through a provider abstraction with retry and delivery status; inbound email through a signed webhook with duplicate protection and threading; a simulated inbox for the demo |
| Team operations | Teams, agent availability, assignment rules (by category to a team; round robin or fewest open tickets within it), queues, escalation policies |
| Knowledge base | Articles with categories, drafts and published versions, search, and suggested articles when a customer writes a ticket |
| Classification | Rules that set category, priority and tags from the subject and text, shown as suggestions an agent can accept |
| Analytics | Volume, backlog, first-response and resolution times, SLA compliance, reopen rate, satisfaction and categories, each with its definition; CSV exports |
| Notifications | In-app notifications and optional email for assignments, mentions, customer replies, SLA warnings and breaches; per-person settings |

### Version 1.1: after launch
- AI classification behind a provider switch, off by default, with human review (section 8)
- Chat widget and social channels
- Customer satisfaction surveys beyond one rating per ticket

### Out of scope
Phone and live chat, billing, a public community forum, and connecting a real mailbox in the public demo (it has no email domain; the simulated inbox shows the same processing).

## 3. Roles and permissions

| Action | Admin | Team lead | Agent | Analyst | Customer |
|---|:-:|:-:|:-:|:-:|:-:|
| Organisation settings, team members, roles | ✓ | | | | |
| Teams, assignment rules, business calendars, SLA policies, escalation rules | ✓ | ✓ (own teams) | | | |
| See all tickets | ✓ | ✓ | ✓ | ✓ | |
| Reply, add internal notes, change status and priority | ✓ | ✓ | ✓ | | |
| Assign and reassign | ✓ | ✓ | Take unassigned, hand back | | |
| Merge tickets | ✓ | ✓ | ✓ | | |
| Saved replies | ✓ | ✓ (shared) | Own | | |
| Knowledge base: write | ✓ | ✓ | ✓ (drafts) | | |
| Knowledge base: publish | ✓ | ✓ | | | |
| Analytics and exports | ✓ | ✓ | ✓ (own team) | ✓ | |
| Audit log | ✓ | ✓ | | ✓ | |
| Own tickets: create, read public messages, reply, rate | | | | | ✓ |

Customers are people at the support organisation's client companies. They sign in to the customer portal only and never see another customer's tickets, internal notes, agent-only fields or other customers' attachments. Checked on the server for every request.

## 4. Ticket rules

1. **Statuses:** New → Open → Pending (waiting on the customer) → Resolved → Closed, plus Escalated. A customer reply to a Pending or Resolved ticket reopens it; to a Closed ticket it starts a new, linked ticket.
2. **Resolved tickets close themselves** after 5 days without a reply. Closed tickets can't be edited.
3. **Numbers** come from a counter per organisation with its prefix and are never reused.
4. **Internal notes** are stored with the visibility `INTERNAL` and are excluded by a single customer-facing query layer used by the portal, email notifications and exports for customers. Tests check every customer endpoint and email.
5. **Attachments:** up to 5 MB each and 20 MB per message; common document, image and log types only; checked by content, not just name; downloaded only by someone allowed to see the message.
6. **Merging** moves the duplicate's messages into the main ticket, closes the duplicate with a link and tells the customer once. It can't be undone; it is audited.
7. **Every change** (assignment, status, priority, merge, SLA pause, escalation) is a ticket event and goes to the audit log.

## 5. SLA rules

- **Business calendar:** working hours per weekday in one time zone (for example London, Monday to Friday 08:00 to 18:00) and a list of holidays. A ticket uses the calendar of its team.
- **Targets** per priority: first response and resolution, in business hours (for example Urgent 1 h / 8 h, Low 24 h / 120 h).
- **First response** stops at the first public reply by an agent. Internal notes and automatic replies don't count.
- **Resolution** stops when the ticket is resolved and starts again if it reopens. It pauses while the ticket is Pending.
- **Elapsed time** is the business minutes between the start and now (or the stop), minus nights, weekends, holidays and paused periods. Each ticket shows the sum line by line, for example: *Started Friday 16:30 London. Counted Friday 16:30 to 18:00 (1 h 30 m) and Monday 08:00 to 09:15 (1 h 15 m); weekend not counted. 2 h 45 m of 4 h used.*
- **Warning** at 75% of a target (configurable), **breach** at 100%. Escalation rules act on either: notify the team lead, raise the priority, move to another team or mark Escalated.
- Changing a priority or a policy applies the new target from that moment; the ticket keeps a record of both.

## 6. Acceptance criteria

1. Customers can only see their own tickets; every customer endpoint is tested against another customer's ticket.
2. Internal notes never appear in customer APIs, the portal, exports for customers or any email to a customer.
3. SLA timers respect working hours, holidays, time zones (including daylight-saving changes) and pauses; worked examples are tested against hand calculations.
4. The same inbound email delivered twice creates one ticket or message, matched by its Message-ID.
5. Attachments can only be downloaded by someone allowed to see the message they belong to.
6. Assignment, escalation and merge actions are audited.
7. Every analytics figure has a written definition, shown next to it and in `docs/ANALYTICS.md`.
8. Every role is tested against its permissions, and every organisation against isolation.

## 7. Edge cases already decided

| Case | Decision |
|---|---|
| Email from an unknown sender | Creates a customer contact (no portal access until invited) and a new ticket |
| Reply email to a closed ticket | New ticket linked to the old one |
| Email that is an automatic reply or bounce | Recorded on the ticket, doesn't reopen it or stop a timer |
| Ticket raised outside working hours | Its timers start at the next working minute |
| Holiday added after tickets are open | Applies to time not yet elapsed; elapsed time already shown is recalculated and the change is audited |
| Agent goes away with open tickets | Tickets stay assigned; the team lead sees them in "assigned to people who are away" |
| Two agents reply at the same moment | Both replies are kept; each sees a notice that the other replied |
| Customer leaves their company | Admin can deactivate the contact; their tickets remain |

## 8. AI classification (version 1.1)

Rules come first and are enough for version 1. AI suggestions, when built, will run through a provider interface that is **off by default**, show the customer data that would be sent before it is turned on, strip email addresses and phone numbers first, never act without an agent accepting the suggestion, and record every call. The public demo will not send data to any AI provider.

## 9. Other requirements

- Works on phones for agents answering tickets and for the customer portal; analytics are built for desktop.
- Accessible (WCAG 2.1 AA checks on every page, light and dark mode).
- Email is never really sent from the public demo; the Sent emails page shows what would have gone out.
- Fictional demo data only, clearly labelled.

## 10. Before real customers use it

A real email domain with SPF, DKIM and DMARC; a provider for inbound email; virus scanning for attachments; a data retention policy; a security review by someone other than the developer; and monitoring with alerts.
