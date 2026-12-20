# Case study: SupportPulse

**Live:** <https://supportpulse-demo.netlify.app> · **Code:** <https://github.com/Gopalkrishna77/supportpulse>

## The problem
Small support teams often work from a shared inbox. Two people answer the same customer, nobody notices the message that was missed, and an internal remark ends up in a reply. Help desks fix that, but many leave their service-level clocks a mystery: a ticket turns red and nobody can say why.

This is an independent portfolio project, not client work. All data in it is fictional.

## The result
One place where email and portal requests become tickets, teams share them out fairly, and each ticket shows how long it has taken against its target, hour by hour. Customers follow their own requests in a portal and find answers in a help centre. Managers get figures that each say what they count.

## Decisions that matter

| Risk | What SupportPulse does |
|---|---|
| An internal note reaching a customer | Customers are served by separate code that reads public messages only, and the email builder accepts nothing but a public reply. The database refuses a customer message marked internal. Tests check the portal and every email. |
| A service-level clock nobody trusts | Time is counted in each team's own business hours, time zone and holidays, without time spent waiting on the customer. Every ticket lists the hours it counted and the days it skipped. |
| A clock that stops when the server sleeps | Elapsed time is never stored. It is worked out from timestamps whenever someone looks, so it is right after any pause. |
| The same email arriving twice | Each email's Message-ID is kept once. Four copies delivered at the same moment make one ticket. |
| A stranger writing into someone's ticket | Only the customer who raised a ticket can join it by email. Anyone else who uses its number starts a new one. |
| Forged messages to the email webhook | Each call needs a signature less than five minutes old. Whatever can be refused without reading the body is refused first, so strangers can't fill the server's memory. |
| Two agents overwriting each other | A change based on an old version is refused with an explanation. Replies are both kept, and the second agent is told about the first. |
| Automation nobody asked for | Classification rules only suggest, and say which words they found. An agent accepts each part. |
| Figures that mislead | Every figure has a definition beside it and is tested against a hand count. There are no rankings of people. |
| One company seeing another's data | Every table carries the company, with database keys that tie records to it. A test walks every endpoint: strangers get nothing, and customers read nothing outside the portal. |

## Found by testing
- **Suggested articles were noisy.** A missing-payout ticket was offered an article about holidays because both said "days". Words now count by how rare they are, so "payouts" outweighs "days".
- **A prepared demo beats a fast one.** Filling a demo with six months of tickets takes about 10 seconds on the free server. The server now keeps one ready, and a visitor is inside in about 2 seconds.
- **Switching to the customer's view asked for staff pages.** The server refused them, so nothing leaked, but the live site's console showed it. The browser test now checks that nothing is refused.

## Quality
127 back-end, 51 front-end and 12 browser tests run on every push. They include business-hours sums worked out by hand (weekends, holidays, clock changes, pauses) and automated accessibility checks on the main pages in light and dark mode. Those tools find many problems but don't replace testing with real users.

## Built with
Java 21, Spring Boot, PostgreSQL, React, Tailwind CSS, Docker, GitHub Actions. Hosted free on Netlify, Render and Neon.

## Limits
- The free server sleeps when idle, so the first visit can take about a minute (53 seconds when measured).
- The demo uses a simulated inbox. A real email provider needs a small adapter and a domain of your own.
- Articles are searched in English only.
- Attachments aren't scanned for viruses.
- No phone, live chat or AI classification in this version.
- The demo's older tickets are generated, so its charts are tidier than real ones would be.
