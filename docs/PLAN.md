# SupportPulse: Plan and progress

Status: **agreed** · 19 December 2026

## Now
- **Stage:** launched at https://supportpulse-demo.netlify.app (milestone 9)
- **Next action:** project 4, VendorFlow

## Milestones

Estimates assume 2–4 hours a day and are rough. Each milestone ends with the app running and its tests passing.

| # | Milestone | Finished when | Days |
|---|---|---|---|
| 1 | **Foundation** | SupportPulse's sign-in, team, audit log, demo sandboxes, mail outbox, UI kit and CI copied and renamed; roles Admin, Team lead, Agent, Analyst, Customer; repository on GitHub with CI green | 3–4 |
| 2 | **Customers, teams and tickets** | Customer companies and contacts; teams and members; categories and tags; tickets with statuses, priorities, assignment and full history; queues | 5–6 |
| 3 | **Conversation** | Public replies and internal notes, attachments with access checks, saved replies, merging duplicates, delivery status of outgoing email | 5–6 |
| 4 | **Customer portal** | Customer accounts and invitations; create, view and reply to own tickets; ratings; tests that no customer sees another's tickets or any internal note | 4–5 |
| 5 | **SLA** | Business calendars with holidays and time zones, policies per priority, timers with pauses, the written breakdown, warnings, breaches and escalation rules, notifications | 6–8 |
| 6 | **Email and assignment** | Outbound email threading; inbound webhook with signature, duplicate guard and threading; simulated inbox; agent availability; assignment rules (by category, round robin, fewest open) | 5–6 |
| 7 | **Knowledge base and classification** | Articles, drafts and publishing, search, help centre in the portal, suggested articles, rule-based classification suggestions | 4–5 |
| 8 | **Analytics and dashboard** | Operations dashboard; volume, backlog, response and resolution times, SLA compliance, reopen rate, satisfaction and categories with definitions; charts and CSV exports | 4–5 |
| 9 | **Launch** | Demo data, deployment, security and accessibility pass, restore test, guide, case study, portfolio entry | 3–4 |

**Total: 39–49 working days**, about 8–10 weeks at 5 days a week.

Each feature follows the same order: migration → back end → tests → screen → end-to-end test.

## Definition of done
- Back-end, front-end and browser tests pass locally and in GitHub's checks
- Accessibility checks pass on every new page in light and dark mode
- New screens checked by eye, on a phone width where agents or customers use them
- PLAN.md progress log and decisions updated; README status updated

## Decisions

| Date | Decision |
|---|---|
| 2026-12-19 | Same stack and hosting as SupportPulse: Spring Boot and React in JavaScript, PostgreSQL; Netlify, Render and Neon free plans, separate services per project |
| 2026-12-19 | Build locally first; deploy in milestone 9 |
| 2026-12-19 | Customers sign in to a separate portal served by its own API package, so internal notes can be kept out of every customer response in one place |
| 2026-12-19 | SLA time is calculated from stored timestamps in the calendar's time zone, so it is right even after the free server has slept |
| 2026-12-19 | Real inbound email needs a domain; the public demo uses a simulated inbox that posts the same signed payload as a real provider would |
| 2026-12-19 | AI classification is version 1.1, off by default; version 1 uses rules |
| 2026-12-19 | Local ports: web app 5200, API 8100; browser tests 5201 and 8101 |
| 2026-12-19 | Roles: Admin, Team lead, Agent, Analyst, Customer. StockPilot's owner role became Admin; the Customer role carries only the portal permission and can't be given or taken away on the team page |
| 2026-12-19 | The organisation's number prefix is for tickets (CH- in the demo) |
| 2026-12-19 | Brand colour teal (#0e5c63 light, #6cc9cf dark), at least 6.6:1 against every surface it is used on; chart and status colours as in StockPilot |
| 2026-12-19 | The copied deploy scripts are switched off until SupportPulse has its own Render service and Netlify site, so they can never deploy over StockPilot |
| 2026-12-19 | Ticket statuses move only along allowed steps (New → Open/Pending/Escalated/Resolved; Resolved → Open or Closed; Closed is final). Resolved tickets close themselves after 5 days |
| 2026-12-19 | Every change to a ticket carries its version; a change based on an old version is refused with "someone else changed this ticket", so nobody overwrites a colleague |
| 2026-12-19 | Assignees must be active admins, team leads or agents in the ticket's team. Agents may only take unassigned tickets or hand back their own; team leads and admins assign anyone in the team |
| 2026-12-19 | Ticket history is permanent (database trigger). The demo records each step at its own past time instead of editing history afterwards |
| 2026-12-19 | Contacts join a company automatically when their email domain matches it |
| 2026-12-19 | Admins create and archive teams; team leads edit the teams they are on. Nobody leaves a team while tickets in it are assigned to them |
| 2026-12-19 | Customers (portal accounts) are refused by every staff endpoint, checked on the server |
| 2026-12-20 | Internal notes are kept out of emails by construction: the customer email builder only accepts the text of a public reply, and customer-facing reads select public messages only. Tests check both, and the demo test checks every captured email |
| 2026-12-20 | Messages and attachments are permanent. Merging doesn't move them: the duplicate is closed and points at the main ticket, whose conversation shows the duplicate's messages labelled "from CH-…" |
| 2026-12-20 | Attachments are checked by their content (PDF, PNG, JPEG, GIF, WebP, text, CSV, Word, Excel), 5 MB each and 20 MB per message, stored in the database, and always downloaded rather than shown, with nosniff |
| 2026-12-20 | Replies don't need the ticket's version: two agents replying at once are both kept, and the second is told that someone else wrote meanwhile |
| 2026-12-20 | A reply's email is queued before the message is saved, so the permanent message can point at it for its delivery status |
| 2026-12-20 | Portal accounts are memberships with the Customer role, made through the same invitation links as staff. A contact is linked to their account the first time they use the portal (matched by the invitation's address); until then the address can't change |
| 2026-12-20 | The portal API starts every call from the signed-in customer's own contact and looks tickets up together with it, so other customers' tickets are simply not found. It reads conversations only through the public-only reader |
| 2026-12-20 | If staff merge another customer's request into a customer's ticket, the portal leaves the other customer's messages and files out |
| 2026-12-20 | Files sent with a new request belong to the ticket's opening description (attachments now always carry their ticket) |
| 2026-12-20 | Ratings: one per ticket (Good, Okay or Poor, with an optional comment), from its requester, once resolved; permanent |
| 2026-12-20 | Replies to a closed request are refused with a pointer to start a new one; email replies to closed tickets will start linked tickets in milestone 6 |
| 2026-12-20 | The demo includes a customer account (Rosa Diaz); a demo-only switch lets the visitor see the portal as her and come back. It works only between a demo sandbox's own demo people |
| 2026-12-20 | SLA rules are written up in [SLA.md](SLA.md). Elapsed time is never stored: it is worked out from timestamps each time, and the minute job only records the moment a warning or breach was reached, once, so a sleeping server catches up without double alerts |
| 2026-12-20 | A ticket's timers count in its team's calendar; no team or no calendar means around the clock in the organisation's time zone |
| 2026-12-20 | A priority change gives running timers the new targets, still counted from the ticket's start; a policy change applies to new tickets and new priorities only, so it never makes open tickets overdue at once |
| 2026-12-20 | Reopening carries the resolution timer on; the time spent resolved becomes a pause. Resolving also stops a first-response timer that had no reply |
| 2026-12-20 | Escalation rules can tell team leads, raise the priority (keeping the targets), mark escalated or move to a team (the assignee stays only if they're in it). Changes are ticket events by SupportPulse and audited |
| 2026-12-20 | Team leads manage the SLA policy, calendars and rules for the whole organisation, as they already do categories; limiting them to their own teams is left for later |
| 2026-12-20 | Staff notifications: in the app by default, email by default for assignments, breaches and escalations; each person can change both per kind |
| 2026-12-20 | Email and assignment rules are written up in [EMAIL.md](EMAIL.md). Only a ticket's requester can join it by email; anyone else using its number starts a new ticket |
| 2026-12-20 | The simulated inbox signs its emails and uses the same checks as the webhook. Adapters for particular email providers are not included |
| 2026-12-20 | The inbound signing secret is stored readable, because checking a signature needs it; only admins can see or replace it |
| 2026-12-20 | SupportPulse may write internal notes (automatic replies, files left out). Customer messages must still be public, enforced by the database |
| 2026-12-20 | Teams leave tickets unassigned, take turns or pick the fewest open. Availability is a simple switch; going away never moves existing tickets |
| 2026-12-20 | Knowledge base and classification rules are written up in [KNOWLEDGE.md](KNOWLEDGE.md). Articles have a working copy and permanent published versions; customer searches read published versions only |
| 2026-12-20 | Articles use ticket categories rather than a second list, and light formatting shown without HTML |
| 2026-12-20 | The help centre is inside the portal, for signed-in customers. A public one would need its own address per organisation |
| 2026-12-20 | Classification rules only suggest; an agent accepts each part or dismisses them, and the decision is stored |
| 2026-12-20 | Every analytics figure is defined in [ANALYTICS.md](ANALYTICS.md) and on the page. Figures are computed on request with the ticket page's own business-time arithmetic; nothing is stored |
| 2026-12-20 | No figures per person. Agents see their own teams only |
| 2026-12-20 | The ticket export leaves out customer names and what customers wrote |
| 2026-12-20 | The demo's older tickets are written in batches with a fixed random seed, with the same rows the app would leave |
| 2026-12-20 | The server keeps one demo prepared, because filling one takes longer than a visitor, or Netlify's proxy, will wait |
| 2026-12-20 | Hosting: own Netlify site, Render service and Neon project, all free; deploys are started by hand after GitHub's checks pass |
| 2026-12-19 | Nothing from the user's former employer is used: no code, data, customers or business rules |

## Accounts needed

GitHub, Netlify, Render and Neon: all already set up. SupportPulse gets its own Render service, Neon project and Netlify site in milestone 9.

## Progress log

| Date | Done | Tested | Known issues / next |
|---|---|---|---|
| 2026-12-19 | Specification copied from the prompt pack; requirements, architecture and milestones agreed; demo business Cloudharbor (London and Toronto teams) agreed; repository created | Nothing to test yet | Next: milestone 1 |
| 2026-12-19 | Milestone 1: StockPilot's foundation copied and renamed (sign-in, team, audit log, demo sandboxes, mail outbox, UI kit, CI, scripts); inventory modules removed; SupportPulse roles and permissions; ticket prefix; teal brand and pulse logo; Cloudharbor demo with its eight support staff; own local databases | 69 back-end, 22 front-end and 5 browser tests passed locally, including accessibility on every page in light and dark mode; screens checked by eye | The dashboard is a getting-started page until tickets exist |
| 2026-12-19 | Milestone 2: customer companies and people (matched by email domain), support teams and members, categories routed to teams, tags; tickets with numbers, statuses, priorities, assignment rules, permanent history and auto-close; queues with counts, filters, search and sorting; Cloudharbor demo with 2 teams, 8 categories, 10 companies and 29 tickets over three weeks | 76 back-end, 25 front-end and 6 browser tests passed locally, including accessibility on every new page in light and dark mode; screens checked by eye | Replies and internal notes come in milestone 3 |
| 2026-12-20 | Milestone 3: public replies emailed to the customer and internal notes that never are; attachments checked by content with access-checked downloads; saved replies (shared and personal) with placeholders; merging duplicates with the customer told; first-response time; delivery status of each reply; demo conversations and saved replies | 81 back-end, 27 front-end and 7 browser tests passed locally, including accessibility in light and dark mode; screens checked by eye | Customers can't reply yet: the portal comes in milestone 4 |
| 2026-12-20 | Milestone 4: customer portal (my requests, new request with files and topic, conversation without internal notes, replies that reopen waiting requests, ratings); invitations and removal from the contact page; customers kept off the team page and every staff endpoint; ratings shown to staff; demo customer and view switch | 85 back-end, 29 front-end and 8 browser tests passed locally, including accessibility on the portal pages in light and dark mode; screens checked on desktop and phone | Staff aren't notified of customer replies yet (milestone 5) |
| 2026-12-20 | Milestone 5: business calendars (hours, time zone, holidays) per team; targets per priority; first-response and resolution timers with pauses, reopening and a written breakdown on each ticket; warnings, breaches and the SLA at risk queue; escalation rules; staff notifications with a bell and per-person settings; demo calendars for London and Toronto, targets and three rules | 98 back-end, 38 front-end and 9 browser tests passed locally, including hand-calculated business-time cases (weekends, holidays, time zones, clock changes, pauses) and accessibility on the new pages in light and dark mode; screens checked by eye | A demo made at a weekend shows few at-risk tickets, because recent history fell outside business hours |
| 2026-12-20 | Milestone 6: signed inbound email webhook with duplicate guard, threading, follow-ups, automatic-reply handling and rate limits; threading headers and acknowledgements on outgoing email; simulated inbox and log of received email; agent availability; assignment rules per team; Assignee away queue; sample emails in the demo | 114 back-end, 42 front-end and 10 browser tests passed locally, including the same email delivered four times at once, and accessibility on the new pages in light and dark mode; screens checked on desktop and phone | No adapter for a real email provider yet |
| 2026-12-20 | Milestone 7: articles with drafts, publishing, versions and take-down; help centre with search and feedback in the portal; suggested articles for customers and agents; classification rules with suggestions agents accept in part; demo with 7 published articles, a draft and five rules | 120 back-end, 48 front-end and 11 browser tests passed locally, including drafts never reaching customers, and accessibility on the new pages in light and dark mode; screens checked on desktop and phone | Search works in English only |
| 2026-12-20 | Milestone 8: analytics by week and team (created, resolved, open, in time, typical times, reopened, ratings, categories) with definitions, six charts with table views, and two CSV exports; dashboard with tickets needing attention and the last 4 weeks; six months of demo history | 124 back-end, 50 front-end and 12 browser tests passed locally, including every figure against a hand count, and accessibility on the new pages in light and dark mode; screens checked on desktop and phone | Opening a demo writes about 300 tickets; check how long it takes on the free server in milestone 9 |
| 2026-12-20 | Milestone 9: launched on Neon, Render and Netlify; a demo opens in about 2 s because one is kept ready (preparing one takes about 10 s); live checks of the webhook (signed, repeated, forged, too large), sign-in limit with faked addresses, cookies, security headers and CSV; every endpoint walked by a test; backup restored and matched exactly; guide, deployment notes and case study; portfolio entry published | 127 back-end, 51 front-end and 12 browser tests; all 5 GitHub checks green | The server takes 53 s to wake after an idle hour |
