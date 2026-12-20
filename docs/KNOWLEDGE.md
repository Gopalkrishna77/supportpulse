# SupportPulse: Knowledge base and classification

This page covers how help articles are written, published and found, and how rules suggest a ticket's category, priority and tags. The code is in `backend/src/main/java/com/supportpulse/`: `knowledge/`, `portal/HelpController.java`, `tickets/ClassificationController.java` and `tickets/WordMatch.java`. The tests are `KnowledgeTest` and `WordMatchTest`.

## Articles

An article has a **working copy**, which staff edit, and **published versions**, which customers read. Publishing copies the working copy into a new version. Versions are permanent: the database refuses to change or delete them.

| State | What customers see |
|---|---|
| Draft | Nothing |
| Published | The article as it is |
| Published, with unpublished edits | The version published before the edits |

| Who | Can |
|---|---|
| Agent | Write, edit and delete drafts, including edits to published articles |
| Team lead, admin | The same, and publish or take down |
| Analyst | Read |
| Customer | Read published versions in the portal's help centre |

Taking an article down hides it from customers at once and keeps its versions. Only an article that was never published can be deleted. If two people edit an article at once, the second to save is told to reload.

Articles use light formatting: `##` headings, `-` and `1.` lists, `**bold**` and `[links](https://…)`. The browser builds the page from that text without using HTML, so nothing written in an article can run as code.

Each customer can say once whether an article helped, and can change their answer.

## Finding articles

**Search** uses PostgreSQL's English full-text search, so "refunding" finds "refund". Titles also match as typed, so half a word is enough. Matches in titles come first.

**Suggestions** compare everything someone wrote with each published article. A word found in the title scores 3 and a word in the text scores 1. Both are multiplied by how rare the word is among your articles, so “payouts” counts for more than “days”. An article is suggested only if at least two different words match and one of them is in the title. Articles scoring half as much as the best one, or less, are left out. At most three are shown:
- to a customer, while they write a request. Links open in a new tab, so they don't lose what they wrote;
- to an agent, above the reply box. **Insert** puts the article's text in the reply, because customers who write by email may not have portal access.

Both read published versions only. The search language is English; other languages would need their own setting.

## Classification rules

A rule has words or phrases to look for and what to suggest: a category, a priority, tags, or any mix.

- Matching looks at the ticket's subject and opening message, and ignores capitals.
- Words match whole: "pay" doesn't match "display". A `*` at the end allows any ending: "pay*" matches "payment".
- Any one of a rule's words is enough.

When several rules match:

| Part | Which one counts |
|---|---|
| Category | The oldest matching rule that has one |
| Priority | The highest |
| Tags | All of them |

**Rules never change a ticket.** The ticket page shows what they suggest, with the rule and the words it found. The agent ticks the parts they agree with and accepts them, or dismisses the lot. Accepted parts go through the same checks and history as any other change. After a decision, the ticket stops suggesting.

Some suggestions are held back:
- what the ticket already has;
- a lower priority than one that was already raised above Normal;
- anything on a resolved or closed ticket.

If the suggested category belongs to another team, moving there is offered too. It isn't offered when the person assigned isn't in that team; the ticket has to be reassigned first.

What was offered and accepted is stored for each ticket, so the rules' usefulness can be measured later.

Team leads and admins edit the rules. There is no AI in this version.
