# SupportPulse

A help desk for software companies and service businesses: tickets by email and a customer portal, internal notes kept apart from what customers see, service-level clocks in each team's business hours with the arithmetic explained, and analytics that say what they count.

**Live demo: <https://supportpulse-demo.netlify.app>** (no sign-up; the free server may take a minute to wake up). Launched 20 December 2026. See the [guide](docs/GUIDE.md), the [case study](docs/CASE_STUDY.md) and how it is [deployed](docs/DEPLOYMENT.md).

**Stack:** Java 21, Spring Boot 4.1, PostgreSQL 16, React 19 (JavaScript), Vite, Tailwind CSS

## Run it locally (Windows)

You need JDK 21 (with `JAVA_HOME` set), Node 22.22 or newer, and PostgreSQL 16.

**Once**, from this folder:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\setup-local-db.ps1
cd frontend
npm ci
```

The script asks for your PostgreSQL admin password, creates SupportPulse's own user and databases, and writes `backend/.env`.

**Each time**, from this folder:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\dev.ps1
```

This opens the API and the web app in two windows and then opens http://localhost:5200. Close the windows to stop them.

No email is really sent. You can read what would have gone out at http://localhost:5200/dev/mailbox. That page shows every email to anyone who can reach it, so it is on only with `APP_DEV_MAILBOX=true` in `backend/.env`, and must never be on for a public site.

## Test it

```powershell
cd backend
.\mvnw.cmd verify
```

```powershell
cd frontend
npm run lint
npm test
```

Back-end tests use the separate `supportpulse_test` database.

**Browser tests** drive Microsoft Edge through whole journeys, including accessibility checks. They start their own API (port 8101) and web app (port 5201) on the test database:

```powershell
cd backend
.\mvnw.cmd package -DskipTests
cd ..\frontend
npm run e2e
```

## Documentation

- [Specification](docs/SPEC.md), [requirements](docs/PRD.md) and [architecture](docs/ARCHITECTURE.md)
- [Service levels](docs/SLA.md): how time is counted
- [Email and assignment](docs/EMAIL.md), including the webhook
- [Knowledge base and classification](docs/KNOWLEDGE.md)
- [Analytics](docs/ANALYTICS.md): what each figure means
- [Plan, decisions and progress](docs/PLAN.md)

An independent portfolio project. All data in it is fictional. The foundation (sign-in, teams, audit log, demo sandboxes, CI) is adapted from [StockPilot](https://github.com/Gopalkrishna77/stockpilot).
