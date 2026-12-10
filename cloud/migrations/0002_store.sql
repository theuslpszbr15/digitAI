-- Loja de Skills e atalhos: shared by users, rated 1-5. Bodies never carry CPF, card numbers or passwords
-- (checked by the app before publishing and again here).
CREATE TABLE IF NOT EXISTS store_items (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL CHECK (kind IN ('skill', 'shortcut')),
  name TEXT NOT NULL,
  description TEXT NOT NULL,
  apps TEXT NOT NULL DEFAULT '[]',
  asks TEXT NOT NULL DEFAULT '[]',
  body TEXT NOT NULL,
  author_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  author_name TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  downloads INTEGER NOT NULL DEFAULT 0,
  rating_sum INTEGER NOT NULL DEFAULT 0,
  rating_count INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS store_items_kind ON store_items(kind, created_at);

CREATE TABLE IF NOT EXISTS store_ratings (
  item_id TEXT NOT NULL REFERENCES store_items(id) ON DELETE CASCADE,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  stars INTEGER NOT NULL CHECK (stars BETWEEN 1 AND 5),
  PRIMARY KEY (item_id, user_id)
);
