-- Knowledge base and rule-based classification. See docs/KNOWLEDGE.md.

-- ---- Articles ----

-- The working copy. Customers never see it: they read the published version.
CREATE TABLE article (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES organization (id),
    title            text NOT NULL CHECK (length(title) BETWEEN 1 AND 150),
    body             text NOT NULL CHECK (length(body) BETWEEN 1 AND 50000),
    category_id      uuid,
    -- Which version is live; empty while the article is a draft or taken down.
    published_number int,
    version          int NOT NULL DEFAULT 0,
    created_by       uuid NOT NULL REFERENCES app_user (id),
    updated_by       uuid NOT NULL REFERENCES app_user (id),
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, category_id) REFERENCES ticket_category (organization_id, id)
);
CREATE INDEX article_org_idx ON article (organization_id, updated_at DESC);

-- What was published, exactly, each time. Permanent.
CREATE TABLE article_version (
    organization_id uuid NOT NULL REFERENCES organization (id),
    article_id      uuid NOT NULL,
    number          int NOT NULL CHECK (number > 0),
    title           text NOT NULL,
    body            text NOT NULL,
    category_id     uuid,
    published_by    uuid NOT NULL REFERENCES app_user (id),
    published_at    timestamptz NOT NULL,
    title_search    tsvector GENERATED ALWAYS AS (to_tsvector('english', title)) STORED,
    body_search     tsvector GENERATED ALWAYS AS (to_tsvector('english', body)) STORED,
    PRIMARY KEY (article_id, number),
    FOREIGN KEY (organization_id, article_id) REFERENCES article (organization_id, id),
    FOREIGN KEY (organization_id, category_id) REFERENCES ticket_category (organization_id, id)
);
CREATE INDEX article_version_search_idx ON article_version USING gin ((title_search || body_search));
CREATE TRIGGER article_version_permanent BEFORE UPDATE OR DELETE ON article_version
    FOR EACH ROW EXECUTE FUNCTION refuse_change();

ALTER TABLE article ADD CONSTRAINT article_published_fk
    FOREIGN KEY (id, published_number) REFERENCES article_version (article_id, number);

-- "Did this help?", one answer per customer, which they can change.
CREATE TABLE article_feedback (
    organization_id uuid NOT NULL REFERENCES organization (id),
    article_id      uuid NOT NULL,
    contact_id      uuid NOT NULL,
    helpful         boolean NOT NULL,
    updated_at      timestamptz NOT NULL,
    PRIMARY KEY (article_id, contact_id),
    FOREIGN KEY (organization_id, article_id) REFERENCES article (organization_id, id),
    FOREIGN KEY (organization_id, contact_id) REFERENCES contact (organization_id, id)
);

-- ---- Classification ----

-- A ticket containing any of the words gets the rest as suggestions. A word ending in * matches
-- any ending.
CREATE TABLE classification_rule (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    words           text[] NOT NULL CHECK (cardinality(words) BETWEEN 1 AND 30),
    category_id     uuid,
    priority        text CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    tags            text[] NOT NULL CHECK (cardinality(tags) <= 5),
    active          boolean NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    CHECK (category_id IS NOT NULL OR priority IS NOT NULL OR cardinality(tags) > 0),
    FOREIGN KEY (organization_id, category_id) REFERENCES ticket_category (organization_id, id)
);
CREATE INDEX classification_rule_org_idx ON classification_rule (organization_id, created_at);

-- What a person did with a ticket's suggestions. One decision per ticket, then they stop showing.
CREATE TABLE classification_decision (
    ticket_id       uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    decided_by      uuid NOT NULL REFERENCES app_user (id),
    accepted        text[] NOT NULL,
    offered         text[] NOT NULL,
    decided_at      timestamptz NOT NULL,
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id)
);
