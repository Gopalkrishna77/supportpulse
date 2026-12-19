-- Customers, support teams, categories, tags and tickets with their history.
-- See docs/PRD.md, sections 3 and 4.

-- Rows that must never change. The demo clean-up may delete one expired demo organisation's rows
-- (see purging() in V2); nothing may ever edit them.
CREATE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND purging(OLD.organization_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION '% rows cannot be changed or deleted', TG_TABLE_NAME;
END
$$;

-- ---- Customers ----

-- A client company of the support organisation.
CREATE TABLE customer_company (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    -- Email from this domain is matched to the company, for example "lakesideyoga.example".
    email_domain    text CHECK (email_domain ~ '^[a-z0-9.-]+\.[a-z]{2,}$'),
    country_code    text CHECK (country_code ~ '^[A-Z]{2}$'),
    notes           text CHECK (length(notes) <= 2000),
    archived_at     timestamptz,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX customer_company_name_idx ON customer_company (organization_id, lower(name));
CREATE UNIQUE INDEX customer_company_domain_idx ON customer_company (organization_id, email_domain)
    WHERE email_domain IS NOT NULL AND archived_at IS NULL;

-- A person who asks for help. May belong to a company; may later get a portal account.
CREATE TABLE contact (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    company_id      uuid,
    full_name       text NOT NULL CHECK (length(full_name) BETWEEN 1 AND 100),
    email           text NOT NULL CHECK (email = lower(email) AND length(email) BETWEEN 3 AND 254),
    phone           text CHECK (length(phone) <= 40),
    job_title       text CHECK (length(job_title) <= 100),
    notes           text CHECK (length(notes) <= 2000),
    archived_at     timestamptz,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, email),
    FOREIGN KEY (organization_id, company_id) REFERENCES customer_company (organization_id, id)
);
CREATE INDEX contact_company_idx ON contact (organization_id, company_id);

-- ---- Teams ----

CREATE TABLE team (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    description     text CHECK (length(description) <= 500),
    archived_at     timestamptz,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX team_name_idx ON team (organization_id, lower(name));

CREATE TABLE team_member (
    organization_id uuid NOT NULL REFERENCES organization (id),
    team_id         uuid NOT NULL,
    user_id         uuid NOT NULL,
    added_at        timestamptz NOT NULL,
    PRIMARY KEY (team_id, user_id),
    FOREIGN KEY (organization_id, team_id) REFERENCES team (organization_id, id),
    FOREIGN KEY (organization_id, user_id) REFERENCES membership (organization_id, user_id)
);
CREATE INDEX team_member_user_idx ON team_member (organization_id, user_id);

-- ---- Categories and tags ----

CREATE TABLE ticket_category (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    -- New tickets in this category go to this team unless someone chooses another.
    team_id         uuid,
    archived_at     timestamptz,
    created_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, team_id) REFERENCES team (organization_id, id)
);
CREATE UNIQUE INDEX ticket_category_name_idx ON ticket_category (organization_id, lower(name));

CREATE TABLE tag (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (name ~ '^[a-z0-9][a-z0-9-]{0,29}$'),
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, name)
);

-- ---- Tickets ----

-- The next ticket number for each organisation. Numbers are never reused.
CREATE TABLE ticket_sequence (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    next_value      int NOT NULL CHECK (next_value > 0)
);

CREATE TABLE ticket (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES organization (id),
    -- The organisation's prefix at the time, then a running number: CH-1042.
    number             text NOT NULL CHECK (length(number) BETWEEN 1 AND 30),
    subject            text NOT NULL CHECK (length(subject) BETWEEN 1 AND 200),
    description        text NOT NULL CHECK (length(description) BETWEEN 1 AND 20000),
    status             text NOT NULL CHECK (status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED', 'RESOLVED', 'CLOSED')),
    priority           text NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    channel            text NOT NULL CHECK (channel IN ('AGENT', 'PORTAL', 'EMAIL')),
    requester_id       uuid NOT NULL,
    company_id         uuid,
    category_id        uuid,
    team_id            uuid,
    assignee_id        uuid,
    idempotency_key    text NOT NULL CHECK (length(idempotency_key) BETWEEN 8 AND 100),
    created_by         uuid REFERENCES app_user (id),
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL,
    resolved_at        timestamptz,
    closed_at          timestamptz,
    version            int NOT NULL DEFAULT 0,
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, number),
    UNIQUE (organization_id, idempotency_key),
    CHECK ((status IN ('RESOLVED', 'CLOSED')) = (resolved_at IS NOT NULL)),
    CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL)),
    FOREIGN KEY (organization_id, requester_id) REFERENCES contact (organization_id, id),
    FOREIGN KEY (organization_id, company_id) REFERENCES customer_company (organization_id, id),
    FOREIGN KEY (organization_id, category_id) REFERENCES ticket_category (organization_id, id),
    FOREIGN KEY (organization_id, team_id) REFERENCES team (organization_id, id),
    FOREIGN KEY (organization_id, assignee_id) REFERENCES membership (organization_id, user_id)
);
CREATE INDEX ticket_queue_idx ON ticket (organization_id, status, updated_at DESC);
CREATE INDEX ticket_assignee_idx ON ticket (organization_id, assignee_id, status);
CREATE INDEX ticket_team_idx ON ticket (organization_id, team_id, status);
CREATE INDEX ticket_requester_idx ON ticket (organization_id, requester_id);
CREATE INDEX ticket_company_idx ON ticket (organization_id, company_id);

CREATE TABLE ticket_tag (
    organization_id uuid NOT NULL REFERENCES organization (id),
    ticket_id       uuid NOT NULL,
    tag_id          uuid NOT NULL,
    PRIMARY KEY (ticket_id, tag_id),
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id),
    FOREIGN KEY (organization_id, tag_id) REFERENCES tag (organization_id, id)
);
CREATE INDEX ticket_tag_tag_idx ON ticket_tag (organization_id, tag_id);

-- Everything that happened to a ticket, in order. Permanent.
CREATE TABLE ticket_event (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    ticket_id       uuid NOT NULL,
    -- Empty for the system, for example closing resolved tickets after 5 days.
    actor_id        uuid REFERENCES app_user (id),
    kind            text NOT NULL CHECK (kind IN ('CREATED', 'STATUS', 'PRIORITY', 'CATEGORY', 'TEAM', 'ASSIGNEE',
                                                  'TAGS', 'SUBJECT')),
    from_value      text CHECK (length(from_value) <= 200),
    to_value        text CHECK (length(to_value) <= 200),
    created_at      timestamptz NOT NULL,
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id)
);
CREATE INDEX ticket_event_ticket_idx ON ticket_event (ticket_id, id);

CREATE TRIGGER ticket_event_permanent BEFORE UPDATE OR DELETE ON ticket_event
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
