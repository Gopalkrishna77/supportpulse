# SupportPulse: Plan and progress

Status: **agreed** · 19 December 2026

## Now
- **Stage:** milestone 1 (foundation) done
- **Next action:** milestone 2, customers, teams and tickets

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
| 2026-12-19 | Nothing from the user's former employer is used: no code, data, customers or business rules |

## Accounts needed

GitHub, Netlify, Render and Neon: all already set up. SupportPulse gets its own Render service, Neon project and Netlify site in milestone 9.

## Progress log

| Date | Done | Tested | Known issues / next |
|---|---|---|---|
| 2026-12-19 | Specification copied from the prompt pack; requirements, architecture and milestones agreed; demo business Cloudharbor (London and Toronto teams) agreed; repository created | Nothing to test yet | Next: milestone 1 |
| 2026-12-19 | Milestone 1: StockPilot's foundation copied and renamed (sign-in, team, audit log, demo sandboxes, mail outbox, UI kit, CI, scripts); inventory modules removed; SupportPulse roles and permissions; ticket prefix; teal brand and pulse logo; Cloudharbor demo with its eight support staff; own local databases | 69 back-end, 22 front-end and 5 browser tests passed locally, including accessibility on every page in light and dark mode; screens checked by eye | The dashboard is a getting-started page until tickets exist |
