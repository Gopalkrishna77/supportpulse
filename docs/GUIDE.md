# SupportPulse: Page by page

This page says what each screen is for, who can change things on it, and where to read the rules behind it. Who may do what is in [PRD.md](PRD.md), section 3.

The public demo signs every visitor in as an admin of *Cloudharbor*, a fictional company that sells online booking software. It has two support teams, in London and Toronto, and six months of tickets. Each visitor gets their own copy, deleted after a few hours.

## Getting in
- **Sign in** (`/login`) with email and password, or choose **Try the live demo**.
- **Forgot password** sends a link that works once, for 30 minutes.
- **Invitations** arrive by email. The link sets a name and password and joins the team with the role the admin chose.
- **Customers** are invited from their contact page and see only the customer portal.

## Daily work

### Dashboard (`/`)
Tickets assigned to you, unassigned, at risk and open. Below: the tickets that most need attention, and the last four weeks in four figures.

### Tickets (`/tickets`)
Queues for your own tickets, unassigned ones, your teams, tickets at risk and tickets whose assignee is away. Filter by status, priority, team or assignee, and search by number, subject or customer.

### One ticket (`/tickets/…`)
- **Conversation:** replies to the customer, and internal notes the customer never sees.
- **Reply box:** saved replies, suggested help articles and attachments. Choose what happens next: wait for the customer, or mark as resolved.
- **Suggestions:** a category, team, priority and tags proposed by your rules. Accept the parts you agree with.
- **Service level:** the time used against each target. **How this was worked out** lists every counted hour, closed day and pause.
- **Assigned to, Details, Customer, Duplicate?:** who has it, its settings, who wrote, and merging it into another ticket.
- **History:** every change, by whom. It can't be edited.

### Customers (`/customers`)
Companies and the people who write in. New senders join a company by their email domain. Invite someone to the portal from their page.

### Knowledge base (`/knowledge`)
Help articles. Agents write them; team leads and admins publish them. Customers see only what was published. See [KNOWLEDGE.md](KNOWLEDGE.md).

### Analytics (`/analytics`)
Volume, speed, service levels, reopened tickets, ratings and categories, by week and team. Each figure says what it counts. Two CSV downloads. See [ANALYTICS.md](ANALYTICS.md).

### Notifications (`/notifications`)
Assignments, customer replies and service-level alerts for you, and how you want to be told.

## Settings

| Page | For | See also |
|---|---|---|
| Organisation | Company details, time zone, ticket number prefix and logo | |
| Team | Invite people, change roles, remove access | |
| Support teams | Who is on each team, who is available, how new tickets are given out | [EMAIL.md](EMAIL.md) |
| Categories and tags | Kinds of request, and the team each goes to | |
| Classification rules | Words that suggest a category, priority or tags | [KNOWLEDGE.md](KNOWLEDGE.md) |
| Service levels | Targets per priority, business hours and holidays | [SLA.md](SLA.md) |
| Escalation rules | What happens when a target is nearly due or missed | [SLA.md](SLA.md) |
| Saved replies | Answers to reuse, shared or your own | |
| Incoming email | A simulated inbox, what arrived, and connecting a provider | [EMAIL.md](EMAIL.md) |
| Sent emails | Every email the app sent or, in the demo, kept instead | |
| Audit log | Who did what and when | |

## Customer portal (`/portal`)
Customers see their own requests, reply, attach files and rate the help. They can search the help centre, and articles are suggested while they write a new request. In the demo, **See the customer portal as Rosa Diaz** shows it from a customer's side.

## Roles

| Role | Mainly does |
|---|---|
| Admin | Everything on the support side |
| Team lead | Assigns tickets, sets up service levels and rules, publishes articles |
| Agent | Answers tickets, writes articles, takes unassigned tickets |
| Analyst | Sees everything, changes nothing |
| Customer | The portal only |
