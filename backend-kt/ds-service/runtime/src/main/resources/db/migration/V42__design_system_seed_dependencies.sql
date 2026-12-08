CREATE TABLE design_system_seed_dependencies (
    design_system_id uuid NOT NULL REFERENCES design_systems(id) ON DELETE CASCADE,
    dependency_id uuid NOT NULL REFERENCES component_deps(id) ON DELETE CASCADE,
    type relation_type NOT NULL,
    "order" integer,
    PRIMARY KEY (design_system_id, dependency_id)
);
