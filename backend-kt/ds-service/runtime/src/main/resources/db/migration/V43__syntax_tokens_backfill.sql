-- Разовое дописывание токенов подсветки кода `syntax.*` и ссылок CodeArea на них (change syntax-color-tokens).
-- Сами данные пишет задача SyntaxTokensBackfill при старте ds-service: записи в черновик идут через блокировку
-- черновика, группы токенов и значения тем, поэтому SQL-миграция их не пишет. Таблица хранит дизайн-системы,
-- существовавшие на момент обновления; новые получают токены из сидов. Отметка `completed_at` ставится
-- в той же транзакции, что и записи дизайн-системы, поэтому повторный старт её не трогает.
CREATE TABLE syntax_tokens_backfill (
    design_system_id uuid PRIMARY KEY REFERENCES design_systems(id) ON DELETE CASCADE,
    completed_at timestamp
);

INSERT INTO syntax_tokens_backfill(design_system_id) SELECT id FROM design_systems;
