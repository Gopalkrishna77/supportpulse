# SupportPulse: How service levels work

This page describes how SupportPulse measures first-response and resolution times, when it warns, and what escalation rules do. The code lives in `backend/src/main/java/com/supportpulse/sla/`. The tests that check these rules against hand calculations are `BusinessTimeTest` and `SlaTest`.

## Calendars

A **business calendar** has:
- a time zone, such as Europe/London;
- opening hours for each weekday, such as Monday to Friday 08:00 to 18:00 (a weekday with no hours is closed);
- a list of holidays.

A closing time of 24:00 means midnight at the end of the day.

Each support team uses one calendar. A ticket's timers count in the calendar of the ticket's team. A ticket with no team, or a team with no calendar, counts **around the clock** in the organisation's time zone.

Working hours are wall-clock times in the calendar's zone. 08:00 is 08:00 on the day the clocks change, so that day's open hours are the same as any other. Time is counted day by day in the calendar's own zone, so a 23- or 25-hour day needs no special case.

## Targets

The **SLA policy** gives each priority two targets in hours of business time:
- **First response:** how long until the first public reply.
- **Resolution:** how long until the ticket is resolved.

Either target can be left empty, meaning no target for that priority.

The demo uses:

| Priority | First response | Resolution |
|---|---|---|
| Urgent | 1 h | 8 h |
| High | 4 h | 24 h |
| Normal | 8 h | 40 h |
| Low | 24 h | 80 h |

When a ticket is created, it gets one timer for each target its priority has. The timer keeps its own copy of the target.

- **Changing a ticket's priority** gives its running timers the new priority's targets. Time is still counted from when the ticket was created, and the timer's warning and breach are worked out again against the new target. Timers that have already stopped keep their old target. The ticket's history records the priority change.
- **Changing the policy** applies to tickets created, or given a new priority, after the change. Running timers keep the target they started with, so a change to the policy never makes existing tickets overdue all at once.

## What counts

Elapsed time is the business time from the timer's start until now, or until it stopped. Paused time is taken off.

| Timer | Stops when | Pauses while | Starts again when |
|---|---|---|---|
| First response | An agent's first public reply. Internal notes don't count. The ticket being resolved, closed or merged also stops it. | Never | Never |
| Resolution | The ticket is resolved, closed, or merged into another | The ticket is Pending (waiting on the customer) | The ticket reopens. The time it spent resolved becomes a pause, so it doesn't count. |

A customer replying to a Pending or Resolved ticket reopens it, so its timer carries on.

## States

| State | Meaning |
|---|---|
| On track | Running, with less than the warning share used |
| Due soon | Running, with at least the warning share used (75% by default, set on the Service levels page) |
| Overdue | Running, and the target has passed |
| Paused | Waiting on the customer |
| Met | Stopped within the target |
| Missed | Stopped after the target |

The **due time** is when the remaining business time runs out, counting forward through the calendar. A paused timer has no due time.

## The written breakdown

Every timer on the ticket page has a **How this was worked out** section. It lists:
- the calendar and its zone;
- when the timer started;
- each stretch of time that counted;
- the days that didn't count (closed days, and holidays by name);
- each pause;
- the total.

For example:

> Clock: London office hours, Mon–Fri 08:00–18:00, Europe/London time.
> Started Fri 18 Dec, 17:00.
> Counted Fri 18 Dec, 17:00–18:00: 1 h
> Counted Mon 21 Dec, 08:00–12:00: 4 h
> Not counted, closed: Sat 19 Dec, Sun 20 Dec.
> Used 5 h of 8 h. Due Mon 21 Dec, 15:00.

A long period shows its first and last six working days, and the days in between as one line.

The breakdown is in the calendar's time zone. The due time shown above it is in the reader's own time zone, marked "your time" when the two differ.

## Background check

Elapsed time is never stored. It is worked out from timestamps whenever someone looks, so it is right even after the free server has slept.

A background check runs every minute. It records the moment a timer reached its warning share (`warned_at`) or its target (`breached_at`). After a sleep it records them when it next runs. Each is recorded once per timer. When it records one, it:
1. adds an event to the ticket's history ("SupportPulse warned that the first response target is nearly due");
2. notifies the assignee, or the team's leads if nobody is assigned;
3. runs the matching escalation rules.

The **SLA at risk** queue lists open tickets with a running timer that has warned or breached. Each row shows Due soon or Overdue.

## Escalation rules

A rule says **when** and **then**.

**When:**
- the target nearly due or overdue;
- optionally, only the first-response or resolution target;
- optionally, only one priority or team.

**Then**, one or more of:
- **Tell the team's leads** (an Escalated notification).
- **Raise the priority** one step. The timers keep their targets, so raising the priority doesn't make the ticket overdue at once.
- **Mark it escalated**, if it is New, Open or Pending.
- **Move it to another team.** The assignee stays only if they are in that team.

Each change is a ticket event by SupportPulse. The rule's name is in the history, and the audit log records "applied *rule* to CH-1042: *actions*". A rule runs at most once per ticket and target, because a warning or breach is recorded once.

The demo has three rules:
- an overdue urgent first reply tells the team leads;
- an overdue resolution marks the ticket escalated and tells the leads;
- a nearly-due high-priority resolution raises the priority to urgent.

## Notifications

Staff get in-app notifications, and email for the kinds they choose, when:

| Event | In the app | By email |
|---|---|---|
| A ticket is assigned to them | On | On |
| A customer replies on their ticket (or on their team's unassigned ticket, for leads) | On | Off |
| A target is nearly due | On | Off |
| A target is overdue | On | On |
| An escalation rule asks for the team leads | On | On |

The table shows the defaults. Each person changes them on the Notifications page. Nobody is notified of their own action, and customers are never notified this way.

## Who can change what

Admins and team leads edit the policy, calendars, team calendars and escalation rules. Agents and analysts can see them.
