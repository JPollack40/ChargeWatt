-- history.db version 1 -> 2: named chargers, plus the per-charge numbers the Chargers screen
-- needs. Runs inside one transaction (SQLiteOpenHelper.onUpgrade). Keeps every existing row.
-- The app splits this file on semicolons, so don't put one inside a comment or a string.

CREATE TABLE IF NOT EXISTS chargers(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    created_t INTEGER NOT NULL);

-- Which charger a charge used (set by you), and which one ChargeWatt suggested.
ALTER TABLE sessions ADD COLUMN charger_id INTEGER;
ALTER TABLE sessions ADD COLUMN suggested_id INTEGER;
-- Highest smoothed watts in the first 3 minutes: what the charger negotiated, before tapering.
ALTER TABLE sessions ADD COLUMN early_peak_w REAL NOT NULL DEFAULT 0;
-- Readings taken while the battery was below 50%, and their watts summed (average = sum / n).
ALTER TABLE sessions ADD COLUMN low_n INTEGER NOT NULL DEFAULT 0;
ALTER TABLE sessions ADD COLUMN low_sum_w REAL NOT NULL DEFAULT 0;

-- Fill the new numbers for existing charges. level_stats holds every reading's watts per %,
-- so the below-50% figures are exact.
UPDATE sessions SET
    low_n = COALESCE((SELECT SUM(l.n) FROM level_stats l WHERE l.session_id = sessions.id AND l.level < 50), 0),
    low_sum_w = COALESCE((SELECT SUM(l.sum_w) FROM level_stats l WHERE l.session_id = sessions.id AND l.level < 50), 0);

-- Early peak from the 10-second readings when they're still kept (30 days), otherwise from the
-- per-% peaks of the levels first reached in the first 3 minutes.
UPDATE sessions SET early_peak_w = COALESCE(
    (SELECT MAX(s.watts) FROM samples s WHERE s.session_id = sessions.id AND s.t <= sessions.start_t + 180000),
    (SELECT MAX(l.peak_w) FROM level_stats l WHERE l.session_id = sessions.id AND l.first_t <= sessions.start_t + 180000),
    0);

CREATE INDEX IF NOT EXISTS sessions_charger ON sessions(charger_id);
