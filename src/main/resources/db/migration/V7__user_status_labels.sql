-- User Status Labels: a user's own display name for a Board column (Settings →
-- Board columns). The status code stays the identity everywhere (applications,
-- history, settings.visible_board_statuses); only the name the user sees
-- changes. "No custom name" is simply no row: the column then shows
-- application_statuses.label, so a status added later needs no row here.
--
-- Additive except for one default name: the web app always showed INTERVIEW_PROCESS
-- as "Interview", and now that every column name comes from this table it keeps doing so.
CREATE TABLE user_status_labels (
    user_id     BIGINT       NOT NULL,
    status_code VARCHAR(50)  NOT NULL,
    label       VARCHAR(100) NOT NULL,
    -- One name per column per user; also the index behind the per-user lookup
    -- and the ON DELETE CASCADE from users.
    CONSTRAINT pk_user_status_labels PRIMARY KEY (user_id, status_code),
    CONSTRAINT fk_user_status_labels_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_user_status_labels_status FOREIGN KEY (status_code) REFERENCES application_statuses (code),
    -- The application trims the name and never stores an empty one; the check
    -- is the safety net for "trimmed and never empty".
    CONSTRAINT ck_user_status_labels_label_trimmed CHECK (label = btrim(label) AND label <> '')
);

UPDATE application_statuses SET label = 'Interview' WHERE code = 'INTERVIEW_PROCESS';
