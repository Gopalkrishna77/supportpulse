# SupportPulse: Architecture

Status: **draft for approval** · 19 December 2026

## 1. Overview

The same shape as InvoiceGuard and StockPilot: one Spring Boot application (a modular monolith), one PostgreSQL database and a separate React front end. Email in and out, SLA checks and notifications run inside the application as background jobs.

```mermaid
flowchart LR
    A[Agents' browser] --> N[Netlify<br/>React app]
    C[Customers' browser<br/>portal] --> N
    N -->|/api proxied| R[Render<br/>Spring Boot]
    E[Email provider<br/>inbound webhook] -->|signed POST| R
    R -->|outbound email| E
    R --> D[(Neon<br/>PostgreSQL)]
```

## 2. Stack

Java 21, Spring Boot 4.1, PostgreSQL 16, Flyway, Spring Security with Spring Session JDBC, React 19 in **JavaScript**, Vite, Tailwind CSS, TanStack Query, JUnit, Vitest and Playwright: the versions StockPilot runs today.

| New need | Choice | Reason |
|---|---|---|
| Business-hours arithmetic | Plain Java with `java.time` | Time zones and daylight saving are built in; the rules must be explainable and tested line by line |
| Search (tickets, knowledge base) | PostgreSQL full-text search | No extra service; good enough for thousands of tickets |
| Attachments | Stored in PostgreSQL (`bytea`), 5 MB each | Render's free disk is wiped on every deploy; a separate object store would add a third account. Revisit for real customers |
| Live updates | Polling every 20 seconds on queues and open tickets | Free hosting sleeps; WebSockets add little at this size |

## 3. Reused from StockPilot

Copied in milestone 1 and renamed. Each project stays independent.

- Identity: sign-in, sessions, password reset, invitations, team page, roles framework
- Audit log with database-enforced append-only rows
- Demo sandboxes ("Try the live demo"), email captured instead of sent, rate limits on the hosts' visitor headers
- Mail outbox with retry and a provider switch (capture or Brevo)
- Security headers, CSRF, error format, idempotency keys
- UI kit, app shell, wake-up screen, chart components that follow the data-viz rules, CSV export with formula guard
- CI (back end, front end, browser, Docker image, secret scan), accessibility tests, deploy and backup scripts

## 4. Free hosting

Netlify (web app), Render (API, free, Singapore) and Neon (database, free): one new service of each, nothing shared with the other projects. Demo sandboxes are sized to Neon's 0.5 GB: about 600 tickets each, well under StockPilot's 10 MB.

## 5. Code layout

```text
backend/src/main/java/com/supportpulse/
    identity/       sign-in, members, roles (copied)
    audit/ mail/ demo/ shared/     (copied)
    customers/      customer companies, contacts, portal accounts
    teams/          teams, members, availability, assignment rules
    tickets/        tickets, events, categories, tags, merge
    conversation/   messages, internal notes, attachments, saved replies
    portal/         the customer-facing API: the only way customers read tickets
    sla/            business calendars, policies, timers, escalation rules
    inbound/        email webhook, parsing, threading, duplicate protection
    knowledge/      articles, search, suggestions
    analytics/      figures, definitions, exports
    notifications/  in-app notifications and settings
frontend/src/features/   one folder per area; portal/ has its own layout
```

## 6. Data model (main tables)

Every table has `organization_id`, with composite foreign keys so rows can't point across organisations.

```mermaid
erDiagram
    CUSTOMER_COMPANY ||--o{ CONTACT : employs
    CONTACT ||--o{ TICKET : requests
    TEAM ||--o{ TICKET : handles
    TEAM ||--o{ TEAM_MEMBER : has
    BUSINESS_CALENDAR ||--o{ TEAM : "works to"
    BUSINESS_CALENDAR ||--o{ HOLIDAY : excludes
    SLA_POLICY ||--o{ SLA_TARGET : "per priority"
    TICKET ||--o{ TICKET_MESSAGE : contains
    TICKET_MESSAGE ||--o{ ATTACHMENT : carries
    TICKET ||--o{ TICKET_EVENT : records
    TICKET ||--o{ SLA_TIMER : "measured by"
    SLA_TIMER ||--o{ SLA_PAUSE : "paused during"
    TICKET ||--o| SATISFACTION : "rated by"
    INBOUND_EMAIL ||--o| TICKET_MESSAGE : becomes
    KNOWLEDGE_ARTICLE ||--o{ ARTICLE_VERSION : "published as"
```

| Table | Notes |
|---|---|
| `ticket` | Number, subject, status, priority, category, team, assignee, requester, company, merged_into, timestamps |
| `ticket_message` | `visibility` PUBLIC or INTERNAL, author (agent, contact or system), body, email Message-ID, delivery status |
| `attachment` | Bytes, size, detected type, SHA-256; inherits the visibility of its message |
| `ticket_event` | Append-only history: who changed what, from and to |
| `sla_timer` | Kind (first response, resolution), target minutes, calendar, started, stopped, breached at; `sla_pause` rows for Pending periods |
| `inbound_email` | Provider, Message-ID (unique per organisation), raw headers, result; the duplicate guard |
| `contact` | Customer person; optional portal account (`app_user` with a CUSTOMER membership) |

## 7. Main design decisions

| Decision | Why |
|---|---|
| Customers are members with a CUSTOMER role, served only by the `portal` package | One sign-in system; a separate API surface makes "never show internal notes" checkable in one place |
| SLA elapsed time is calculated from stored timestamps, not counted by a ticking job | The free server sleeps; whenever anyone looks, the figure is exact. A job only sends warnings and runs escalations, and catches up after waking |
| Business minutes computed day by day in the calendar's time zone | Handles daylight-saving days (23 or 25 hours) and holidays without special cases; each counted span becomes a line of the explanation |
| Inbound email as a normalised JSON webhook signed with a per-organisation secret | Works with any provider that can forward email (Postmark, Mailgun, SendGrid); the demo's simulated inbox posts the same payload |
| Duplicate guard: unique Message-ID per organisation, insert-first | A retry or double delivery fails the insert and is reported as a duplicate, even when two arrive at once |
| Threading by the ticket number in the subject, then `In-Reply-To`/`References` | Works when customers change the subject or reply from a phone |
| Analytics computed on request from tickets and events, with definitions in one file | Small data; figures are never stale |

## 8. API outline

`/api/v1/tickets`, `/tickets/{id}/messages`, `/tickets/{id}/assignments`, `/tickets/{id}/merge`, `/teams`, `/customers`, `/contacts`, `/business-calendars`, `/sla-policies`, `/escalation-rules`, `/saved-replies`, `/knowledge-base`, `/analytics`, `/notifications`, `/inbound/email`, and the customer side under `/api/v1/portal/...`. Lists are paged and filterable; errors use the shared problem format; OpenAPI is generated from the code.

## 9. Screens

**Agents:** Operations dashboard · Queues (mine, unassigned, team, breaching soon) · Ticket (conversation, notes, SLA breakdown, history, customer details) · Customers · Teams and availability · Assignment rules · Business calendars and SLA policies · Escalation rules · Saved replies · Knowledge base · Analytics · Notification settings · Simulated inbox (demo) · Settings (organisation, team, audit log, sent emails).

**Customers (portal):** Sign in · My tickets · New ticket (with suggested articles) · Ticket conversation · Rate the answer · Help centre (published articles).

## 10. Threat model additions

| Threat | Control |
|---|---|
| A customer reading another customer's ticket or attachment | Portal queries always filter by the signed-in contact; 404 otherwise; tests try every endpoint across customers |
| Internal note leaking to a customer | Only the portal package and the customer email builder read messages for customers, and both select PUBLIC only; tests and a database view enforce it |
| Forged inbound email webhook | HMAC signature with a per-organisation secret and a timestamp window; replays rejected |
| Spoofed sender address in email | Sender matched to a contact only within the organisation; replies from unknown addresses start new tickets rather than joining existing ones |
| Malicious attachments | Type detected from content, size limits, download as attachment with `nosniff`, never shown inline except images; virus scanning listed for real customers |
| Spam ticket floods | Rate limits per sender and per organisation; demo inbox limited |
| HTML in emails | Stored as text; HTML converted to text on the server; nothing customer-written is rendered as HTML |
