# SupportPulse: Email and assignment

This page covers how email gets in and out, and how new tickets find someone to answer them. The code is in `backend/src/main/java/com/supportpulse/`: `inbound/`, `mail/`, `tickets/EmailThreading.java` and `tickets/AutoAssignment.java`. The tests are `InboundTest`, `EmailTextTest` and `AssignmentTest`.

## Receiving email

An email provider receives the support address's mail and posts each email as JSON to:

`POST /api/v1/inbound/email/{organizationId}`

The address and the signing secret are on **Settings > Incoming email** (admins only). Most providers post their own format, so connecting one needs a small adapter that produces the JSON below and signs it. The adapter isn't included.

### Payload

| Field | Meaning |
|---|---|
| `messageId` | The email's Message-ID. Required: it is the duplicate guard |
| `from.email`, `from.name` | The sender. The address is required |
| `subject` | May be empty |
| `text`, `html` | The text is used if there is any; otherwise the HTML is turned into text |
| `inReplyTo`, `references` | The threading headers; `references` is a list |
| `autoSubmitted` | The Auto-Submitted header, if any |
| `attachments` | A list of `fileName` and `contentBase64` |

The whole body can be up to 30 MB; `APP_INBOUND_MAX_MEGABYTES` changes that. A larger one gets 413. Only three are read at once and others wait up to 10 seconds; a provider that gets 503 should try again.

### Signature

| Header | Value |
|---|---|
| `X-SupportPulse-Timestamp` | Unix time in seconds |
| `X-SupportPulse-Signature` | `sha256=` and the lower-case hex HMAC-SHA256 of `timestamp.body`, using the secret |

A missing, wrong or more than five-minute-old signature gets 401. So does an unknown organisation, so nobody can probe for valid ones. Replacing the secret stops the old one at once.

A new email gets 202. An email received before gets 200 with `"duplicate": true`, and nothing is done again, even when both copies arrive at the same moment.

### Which ticket it belongs to

1. A ticket number in the subject, such as `[CH-1042]`.
2. Otherwise `In-Reply-To` and `References`, matched against emails sent and received.

**Only the ticket's requester can join it by email.** Anyone else who uses its number starts a new ticket, and the log says why. This compares the From address, which can be forged: the provider must reject mail that fails SPF, DKIM or DMARC checks.

A merged ticket's email goes to the ticket it was merged into.

### What becomes of it

| Result | When |
|---|---|
| New ticket | It answers no ticket. Unknown senders become contacts, without portal access |
| Added to ticket | It answers an open or resolved ticket. Pending and resolved tickets reopen |
| Follow-up ticket | It answers a closed ticket. The new ticket links to the old one |
| Automatic reply | Out-of-office messages and bounces. Noted on the ticket internally; nothing reopens and no timer stops |
| Ignored | It came from the organisation's own support address |
| Too many | More than 20 an hour from one sender, or 300 for the organisation. It is logged without its text, so it needs sending again |

The quoted earlier conversation is cut off. Attachments pass the same checks as uploads; refused ones are left out and an internal note says why.

## Sending email

Every email has its own Message-ID. Emails about a ticket also carry `In-Reply-To` and `References`, so they stay in one conversation, and `Reply-To` with the organisation's support address. New email tickets are acknowledged; those emails are marked `Auto-Submitted`, so other systems don't answer them.

## Simulated inbox

The simulated inbox writes an email as a customer would, signs it with the organisation's secret and passes it through the same signature check and processing. The demo uses it because it has no email domain.

## Assignment

Each team chooses what happens to unassigned tickets that arrive in it:

| Rule | Who gets it |
|---|---|
| Leave unassigned | Nobody, until someone takes it |
| Take turns (round robin) | The next available member |
| Fewest open tickets | The available member with the fewest; ties take turns |

The rule runs when a ticket is created in the team or moved to it, by a person or an escalation rule. It doesn't run when someone hands a ticket back. The history shows SupportPulse as the one who assigned it, and the audit log names the rule.

**Available** means an active admin, team lead or agent on the team who isn't marked away. People set their own availability in the sidebar; team leads and admins can set it for others. Going away doesn't move anyone's tickets: the **Assignee away** queue lists them, so a lead can decide.
