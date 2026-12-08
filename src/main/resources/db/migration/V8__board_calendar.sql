-- Board calendar: the interview calendar popup (GET /api/calendar) can show
-- each company in its own color. The setting is opt-in, off by default.
--
-- Additive: a column with a constant default and a new table; no existing row
-- is read or rewritten.
ALTER TABLE settings ADD COLUMN calendar_company_colors BOOLEAN NOT NULL DEFAULT FALSE;

-- Company Colors: the calendar color a user's company keeps across refreshes,
-- assigned the first time the company appears on the calendar and never
-- changed afterwards. color_key names a color of the web app's palette (e.g.
-- 'c4' or a dedicated one such as 'c-cato'); several companies may hold the
-- same key over time (an archived company's color can be reused). Deleting the
-- company (or the user) deletes its color.
CREATE TABLE company_colors (
    user_id    BIGINT      NOT NULL,
    company_id BIGINT      NOT NULL,
    color_key  VARCHAR(30) NOT NULL,
    -- One color per company; also the index behind the per-user lookup and the
    -- ON DELETE CASCADE from users.
    CONSTRAINT pk_company_colors PRIMARY KEY (user_id, company_id),
    CONSTRAINT fk_company_colors_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    -- The company must be the same user's.
    CONSTRAINT fk_company_colors_company FOREIGN KEY (company_id, user_id) REFERENCES companies (id, user_id) ON DELETE CASCADE,
    CONSTRAINT ck_company_colors_color_key_not_blank CHECK (color_key = btrim(color_key) AND color_key <> '')
);
