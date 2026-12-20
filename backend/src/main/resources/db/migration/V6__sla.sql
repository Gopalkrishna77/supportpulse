-- Service levels: business calendars, targets, timers with pauses, escalation rules and
-- notifications for staff. See docs/PRD.md, section 5, and docs/SLA.md.

-- ---- Business calendars ----

CREATE TABLE business_calendar (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    time_zone       text NOT NULL CHECK (length(time_zone) BETWEEN 1 AND 60),
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX business_calendar_name_idx ON business_calendar (organization_id, lower(name));

-- Working hours, one span per weekday (1 = Monday). Minutes from midnight; 1440 is midnight at
-- the end of the day. A weekday without a row is closed.
CREATE TABLE calendar_day (
    organization_id uuid NOT NULL REFERENCES organization (id),
    calendar_id     uuid NOT NULL,
    weekday         int NOT NULL CHECK (weekday BETWEEN 1 AND 7),
    opens_minute    int NOT NULL CHECK (opens_minute BETWEEN 0 AND 1439),
    closes_minute   int NOT NULL CHECK (closes_minute BETWEEN 1 AND 1440),
    PRIMARY KEY (calendar_id, weekday),
    CHECK (closes_minute > opens_minute),
    FOREIGN KEY (organization_id, calendar_id) REFERENCES business_calendar (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE holiday (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    calendar_id     uuid NOT NULL,
    day             date NOT NULL,
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    UNIQUE (calendar_id, day),
    FOREIGN KEY (organization_id, calendar_id) REFERENCES business_calendar (organization_id, id) ON DELETE CASCADE
);

-- A ticket's timers count in its team's business hours. A team without a calendar works
-- around the clock.
ALTER TABLE team
    ADD COLUMN calendar_id uuid,
    ADD CONSTRAINT team_calendar_fk FOREIGN KEY (organization_id, calendar_id) REFERENCES business_calendar (organization_id, id);

-- ---- Targets ----

CREATE TABLE sla_settings (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    -- A timer warns once this share of its target is used.
    warn_percent    int NOT NULL DEFAULT 75 CHECK (warn_percent BETWEEN 10 AND 95),
    updated_at      timestamptz NOT NULL
);

-- Business minutes allowed, per priority. Empty means no target for that priority.
CREATE TABLE sla_target (
    organization_id         uuid NOT NULL REFERENCES organization (id),
    priority                text NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    first_response_minutes  int CHECK (first_response_minutes BETWEEN 1 AND 525600),
    resolution_minutes      int CHECK (resolution_minutes BETWEEN 1 AND 525600),
    PRIMARY KEY (organization_id, priority)
);

-- ---- Timers ----

CREATE TABLE sla_timer (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    ticket_id       uuid NOT NULL,
    kind            text NOT NULL CHECK (kind IN ('FIRST_RESPONSE', 'RESOLUTION')),
    target_minutes  int NOT NULL CHECK (target_minutes > 0),
    started_at      timestamptz NOT NULL,
    -- When it stopped: the first public reply, or the ticket being resolved. Empty while running.
    stopped_at      timestamptz,
    -- Set by the background check: the moment the warning share or the target was reached.
    warned_at       timestamptz,
    breached_at     timestamptz,
    UNIQUE (ticket_id, kind),
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id)
);
CREATE INDEX sla_timer_running_idx ON sla_timer (organization_id) WHERE stopped_at IS NULL AND breached_at IS NULL;

-- Time that doesn't count: waiting on the customer, or resolved before being reopened.
CREATE TABLE sla_pause (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    timer_id        uuid NOT NULL REFERENCES sla_timer (id),
    reason          text NOT NULL CHECK (reason IN ('PENDING', 'RESOLVED')),
    started_at      timestamptz NOT NULL,
    ended_at        timestamptz,
    CHECK (ended_at IS NULL OR ended_at >= started_at)
);
CREATE INDEX sla_pause_timer_idx ON sla_pause (timer_id, started_at);
CREATE UNIQUE INDEX sla_pause_open_idx ON sla_pause (timer_id) WHERE ended_at IS NULL;

ALTER TABLE ticket_event DROP CONSTRAINT ticket_event_kind_check;
ALTER TABLE ticket_event ADD CONSTRAINT ticket_event_kind_check CHECK (kind IN ('CREATED', 'STATUS', 'PRIORITY', 'CATEGORY',
    'TEAM', 'ASSIGNEE', 'TAGS', 'SUBJECT', 'MERGED_INTO', 'MERGED_FROM', 'SLA_WARNING', 'SLA_BREACHED', 'RULE'));

-- ---- Escalation rules ----

CREATE TABLE escalation_rule (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES organization (id),
    name               text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    fires_on           text NOT NULL CHECK (fires_on IN ('WARNING', 'BREACH')),
    timer_kind         text CHECK (timer_kind IN ('FIRST_RESPONSE', 'RESOLUTION')),
    only_priority      text CHECK (only_priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    only_team_id       uuid,
    notify_team_leads  boolean NOT NULL DEFAULT false,
    raise_priority     boolean NOT NULL DEFAULT false,
    mark_escalated     boolean NOT NULL DEFAULT false,
    move_to_team_id    uuid,
    active             boolean NOT NULL DEFAULT true,
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL,
    CHECK (notify_team_leads OR raise_priority OR mark_escalated OR move_to_team_id IS NOT NULL),
    FOREIGN KEY (organization_id, only_team_id) REFERENCES team (organization_id, id),
    FOREIGN KEY (organization_id, move_to_team_id) REFERENCES team (organization_id, id)
);

-- ---- Notifications for staff ----

CREATE TABLE notification (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    user_id         uuid NOT NULL,
    kind            text NOT NULL CHECK (kind IN ('ASSIGNED', 'CUSTOMER_REPLIED', 'SLA_WARNING', 'SLA_BREACHED', 'ESCALATED')),
    ticket_id       uuid,
    title           text NOT NULL CHECK (length(title) BETWEEN 1 AND 200),
    body            text CHECK (length(body) <= 1000),
    created_at      timestamptz NOT NULL,
    read_at         timestamptz,
    FOREIGN KEY (organization_id, user_id) REFERENCES membership (organization_id, user_id),
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id)
);
CREATE INDEX notification_user_idx ON notification (organization_id, user_id, created_at DESC);
CREATE INDEX notification_unread_idx ON notification (organization_id, user_id) WHERE read_at IS NULL;

-- Which notifications each person wants, and how. No row means the defaults.
CREATE TABLE notification_setting (
    organization_id uuid NOT NULL REFERENCES organization (id),
    user_id         uuid NOT NULL,
    kind            text NOT NULL CHECK (kind IN ('ASSIGNED', 'CUSTOMER_REPLIED', 'SLA_WARNING', 'SLA_BREACHED', 'ESCALATED')),
    in_app          boolean NOT NULL,
    by_email        boolean NOT NULL,
    PRIMARY KEY (organization_id, user_id, kind),
    FOREIGN KEY (organization_id, user_id) REFERENCES membership (organization_id, user_id)
);
