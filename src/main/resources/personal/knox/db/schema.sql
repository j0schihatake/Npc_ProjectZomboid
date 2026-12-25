CREATE TABLE IF NOT EXISTS settings(key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS data(kind TEXT NOT NULL, id TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(kind,id));
CREATE TABLE IF NOT EXISTS names(culture TEXT NOT NULL, gender TEXT NOT NULL, kind TEXT NOT NULL, value TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS professions(key TEXT PRIMARY KEY, label TEXT NOT NULL, perks TEXT NOT NULL, levels TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);
INSERT OR IGNORE INTO meta(key,value) VALUES('schema_version','3');
CREATE INDEX IF NOT EXISTS names_lookup ON names(culture,gender,kind);
CREATE INDEX IF NOT EXISTS data_kind ON data(kind);
CREATE TABLE IF NOT EXISTS factions(id TEXT PRIMARY KEY, name TEXT NOT NULL, relation INTEGER NOT NULL DEFAULT 0, data TEXT NOT NULL DEFAULT '');
CREATE TABLE IF NOT EXISTS alife_actors(
    id TEXT PRIMARY KEY,
    faction_id TEXT NOT NULL,
    generation INTEGER NOT NULL CHECK(generation >= 1),
    revision INTEGER NOT NULL CHECK(revision >= 1),
    lifecycle TEXT NOT NULL,
    x REAL NOT NULL,
    y REAL NOT NULL,
    z REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS alife_actors_faction ON alife_actors(faction_id);
