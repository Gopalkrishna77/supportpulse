# Deploying SupportPulse (free hosting)

Status: **live since 2026-12-20.**

| Part | Where | Update it with |
|---|---|---|
| Web app | <https://supportpulse-demo.netlify.app> | `scripts/deploy-web.ps1` |
| API | <https://supportpulse-api.onrender.com> (Render, free, Singapore) | `scripts/deploy-api.ps1`, once GitHub's checks pass |
| Database | Neon project `supportpulse` (PostgreSQL 16, free, Singapore) | Migrations run when the API starts |

SupportPulse has its own Render service, Neon project and Netlify site. Render's automatic deploys are off: pushing to GitHub deploys nothing until the checks pass and `scripts/deploy-api.ps1` runs. The keys the scripts use are in `.env.deploy`, which Git ignores. Never put them in Git, chat or screenshots.

## 1. Database: Neon
1. Create a project called `supportpulse` with **PostgreSQL 16**, in Singapore if it is offered.
2. Copy the **direct** connection details (connection pooling off): host, database, user and password.

## 2. API: Render
1. **New → Blueprint**, select the GitHub repository. Render reads `render.yaml`.
2. Enter:

| Key | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://HOST/DATABASE?sslmode=require` |
| `DB_USERNAME` | Neon user |
| `DB_PASSWORD` | Neon password |
| `APP_WEB_ORIGIN` | The Netlify address, `https://YOUR-SITE.netlify.app`, no trailing slash |

3. When it is live, `https://YOUR-API.onrender.com/health` shows `{"status":"UP"}`.

`render.yaml` already turns sign-ups off, the demo on and real email off.

**Never set `APP_DEV_MAILBOX=true` on a public server.** It shows every email, including password-reset links, to anyone.

### The public demo
Filling a demo with six months of tickets takes about 10 seconds on the free server. So the server keeps **one demo ready**: it prepares one when it starts, and the next 90 seconds after a visitor takes it. A visitor who comes when none is ready waits while one is made. A prepared demo nobody takes is thrown away after 3 hours, because "2 hours ago" would stop being true.

| Key | Value on Render | Meaning |
|---|---|---|
| `APP_DEMO_MAX_LIVE` | `60` | Most demos at one time, at about 1.5 MB each. Neon's free plan stores 0.5 GB |
| `APP_DEMO_LIFETIME_HOURS` | `6` | Age at which a visitor's demo is deleted |
| `APP_DEMO_PER_ADDRESS_PER_HOUR` | `5` | New demos per network address |
| `APP_DEMO_PREPARE_AHEAD` | `true` (the default) | Keep one ready |
| `APP_INBOUND_MAX_MEGABYTES` | `8` | Largest email the webhook accepts. The free server has 512 MB of memory |

## 3. Web app: Netlify
1. Fill in the Render address and the site ID in `scripts/deploy-web.ps1`, then run it. It builds locally and uploads the files, so Netlify never needs the repository.
2. If the site's address differs from the one given to Render, update `APP_WEB_ORIGIN` there.

## 4. Check it
- `https://YOUR-SITE.netlify.app/api/v1/status` shows the version you deployed and `"database":"UP"`.
- A demo opens, its analytics have figures and a CSV downloads.
- The customer portal opens from the demo banner.
- On **Incoming email**, the webhook address is the Render one.

## Going beyond a demo
Before using it for a real business:
- turn the demo off, turn sign-ups on for long enough to create your organisation, then turn them off again;
- set `APP_MAIL_PROVIDER=brevo`, `BREVO_API_KEY` and `APP_MAIL_FROM_EMAIL`, with a domain that has SPF, DKIM and DMARC;
- add an adapter for your inbound email provider ([EMAIL.md](EMAIL.md));
- move off the free plans, which sleep and have no uptime promise;
- schedule the backup below, and add virus scanning for attachments.

## Rollback
- **Web app or API:** redeploy an earlier version from the Netlify or Render dashboard.
- **Database:** migrations only go forwards. Fix a bad one with a new migration.

## Backup and restore
1. Run `scripts/backup-db.ps1`. It writes a private SQL file to `backups/`, which Git ignores.
2. Restore it into an **empty** PostgreSQL 16 database: `psql -v ON_ERROR_STOP=1 -1 -d EMPTY_DATABASE -f FILE`.

Don't use `pg_dump` alone: Neon adds a setting that other servers refuse, and the script removes it.

Tested on 2026-12-20: organisations, tickets, messages, events, timers, ratings, articles and audit entries matched the live database exactly, and the ticket history still refused edits.
