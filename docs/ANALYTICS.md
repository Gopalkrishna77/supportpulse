# SupportPulse: What the analytics count

This page defines every figure on the Analytics page and in its exports. The same definitions are shown on the page itself. The code is in `backend/src/main/java/com/supportpulse/analytics/` and `sla/SlaOutcomes.java`. `AnalyticsTest` checks each figure against numbers worked out by hand.

## Rules for every figure

- **Period:** the last 4, 12 or 26 weeks, including the current one, which is still running.
- **Weeks** start on Monday at midnight in the organisation's time zone.
- **Duplicates** merged into another ticket never count.
- **Teams:** a ticket counts for the team it is in now.
- **Fresh:** figures are worked out from the tickets each time the page opens. Nothing is stored, so changing a team's business hours also changes past figures, as it does on the ticket page.
- **No figures per person.** Support work varies too much for a ranking to be fair, and rankings reward the easy tickets.

## Who sees what

| Role | Sees |
|---|---|
| Admin, team lead, analyst | Every team |
| Agent | The teams they are on |
| Customer | Nothing |

## Figures

| Figure | Definition |
|---|---|
| Created | Tickets that arrived in the period |
| Resolved | Tickets whose latest resolution was in the period. A reopened ticket counts once, when it was finally resolved |
| Open | Tickets not resolved or closed at that moment, read from each ticket's history. Tickets waiting on the customer are included |
| Overdue | Open tickets with a running target that has passed. The background check records this, so it can lag by a minute |
| In time | Of the targets that finished in the period, the share finished within the target |
| Typical time | The median, in the team's business hours, without pauses |
| 9 in 10 within | The smallest time that at least 90% of tickets finished within |
| Reopened | Of the tickets resolved at least once in the period, the share opened again since |
| Rated good | Of the ratings given in the period, the share that were Good |
| Category time | The median resolution time of the category's tickets resolved in the period |

**A first reply** is the first public reply. If a ticket was resolved without one, the resolution counts as the reply.

**Only tickets with a target are timed.** If a priority has no first-reply target, its tickets don't count towards first replies.

## Read with care

- **In time** leaves out targets that are still running, so a team with many old overdue tickets can look better than it is. That is why the number overdue now is shown beside it.
- **Reopened** is low for the latest weeks, because those tickets have had less time to come back.
- **Ratings** come only from customers who chose to rate.
- **A week with few tickets** can jump from 0% to 100%. The number behind each percentage is always shown.

## Example

Business hours are Monday to Friday, 08:00 to 18:00.

A ticket arrives on Friday at 16:00. The first reply is on Monday at 09:00, and it is resolved on Monday at 12:00.

- First reply: 2 hours on Friday and 1 on Monday, so **3 hours**.
- Resolution: 2 hours on Friday and 4 on Monday, so **6 hours**.

## Exports

| File | Holds |
|---|---|
| Weeks as CSV | One line per week, with the counts behind each percentage |
| Tickets as CSV | One line per ticket created in the period |

Both follow the chosen period and team. The ticket file has no customer names, no addresses and nothing customers wrote. Text that a spreadsheet would run as a formula is made harmless. Each export is recorded in the audit log.
