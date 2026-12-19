# SupportPulse: Original specification

Copied unchanged from the project prompt pack (December 2026). The PRD records what version 1 builds from it.

```text
COMMON REQUIREMENTS FOR ALL SEVEN - Prefer a modular monolith; do not
introduce microservices without a strong reason. - Multi-tenant
isolation if multiple organizations can use the product. - Server-side
authorization on every protected operation; frontend route guards are
not security. - Versioned database migrations, foreign keys,
constraints, indexes and transactions. - Validate all input on both
frontend and backend. - Consistent API errors, pagination, filtering and
sorting. - UTC timestamps, explicit timezone handling and decimal-safe
money calculations. - Password hashing using a modern algorithm; secure
token/session lifecycle. - Rate limiting, secure headers, safe CORS,
file-upload protections and audit logs. - Never commit secrets. Provide
.env.example with placeholders only. - Unit, integration, authorization,
tenant-isolation and end-to-end tests. - Docker Compose local
environment, CI pipeline, health checks and structured logs. - README,
architecture diagram, ERD, API docs, setup guide, deployment runbook and
backup/restore instructions. - Fictional seed/demo data only. Never use
employer-owned code, private data or credentials. - Clearly identify
assumptions, limitations and any work requiring
legal/security/compliance review. - Never claim tests passed unless they
were actually run.

============================================================ 5.
SUPPORTPULSE — CUSTOMER SUPPORT TICKETING & SLA ANALYTICS
============================================================

ROLE Build SupportPulse for SaaS companies and service businesses.
Manage customer tickets, assignment, communication, SLA timers,
escalations, satisfaction and team analytics.

USERS Support agent, team lead, support admin, customer/end user and
read-only analyst.

CORE WORKFLOWS Customer submits ticket -> classify and prioritize ->
assign to team/agent -> communicate -> track SLA -> escalate if needed
-> resolve -> collect satisfaction -> analyze performance.

MODULES A. Tickets: ticket number, subject, description, requester,
category, priority, tags and status
(new/open/pending/escalated/resolved/closed). Assignment, reassignment,
duplicate/merge and event history. B. Conversation: threaded replies,
internal notes distinct from customer-visible messages, attachments,
saved replies and message delivery status. C. Customer portal:
authenticated customers create and view only their own tickets, reply
and upload permitted attachments. D. SLA: business calendars, working
hours, holidays, time zones, first-response and resolution targets,
pause rules, warnings and escalation. Explain elapsed-time calculations.
E. Email integration: provider abstraction, inbound email processing
design, idempotent ingestion, delivery status and retry. F. Team
operations: teams, agent availability, assignment rules, workload queues
and escalation policies. G. Knowledge base: optional articles and
searchable help content. H. Analytics: volume, backlog, first-response
time, resolution time, SLA compliance, reopen rate, satisfaction and
issue categories. Provide definitions and context; avoid misleading
agent rankings. I. Optional AI classification: rule-based first; AI
behind provider abstraction with human review. Do not send personal data
to an external AI provider without explicit configuration, disclosure
and safeguards.

SUGGESTED DATA MODEL Organization, User, Role, Team, TeamMembership,
Customer, Ticket, TicketMessage, TicketAttachment, TicketEvent,
TicketCategory, TicketTag, TicketAssignment, SLAPolicy,
BusinessCalendar, SLATimer, EscalationRule, SavedReply,
KnowledgeArticle, SatisfactionResponse, Notification, AuditEvent.

API AREAS /api/v1/tickets, /tickets/{id}/messages,
/tickets/{id}/assignments, /teams, /customers, /sla-policies,
/escalations, /knowledge-base, /analytics, /notifications.

FRONTEND SCREENS Operations dashboard; agent queue; ticket
details/conversation; customer portal; team/agent management; SLA
editor; escalation settings; knowledge base; analytics; notification
settings.

ACCEPTANCE TESTS - Customers can only see their own tickets. - Internal
notes never appear in customer APIs or notifications. - SLA timers
respect working hours, holidays, time zones and pause states. -
Duplicate inbound email does not create duplicate tickets/messages. -
Attachments require authorization. - Assignment/escalation actions are
audited. - Analytics calculations have documented definitions.
```
