-- Placeholder schema object so we can prove Flyway migrations run on startup.
CREATE TABLE schema_info (
    id         BIGSERIAL PRIMARY KEY,
    version    VARCHAR(50)  NOT NULL,
    applied_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

INSERT INTO schema_info (version) VALUES ('v1');
