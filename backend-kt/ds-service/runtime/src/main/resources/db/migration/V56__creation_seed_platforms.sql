ALTER TABLE design_system_creation_operations
    ADD COLUMN seed_compose boolean NOT NULL DEFAULT true,
    ADD COLUMN seed_web boolean NOT NULL DEFAULT true;
