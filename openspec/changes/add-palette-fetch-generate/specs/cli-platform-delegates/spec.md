## MODIFIED Requirements

### Requirement: Platform delegate contract

CLI SHALL expose a `PlatformDelegate` port that declares a toolchain id, the set of target platforms it serves, the set of capabilities it supports, a `doctor` check, and a `run` operation.

#### Scenario: Делегат объявляет платформы и capability

- **WHEN** a delegate is registered
- **THEN** it MUST declare a non-blank lowercase toolchain id matching `[a-z][a-z0-9-]*`
- **THEN** it MUST declare the target platforms it serves
- **THEN** it MUST declare which of `THEME`, `COMPONENTS`, `PALETTE`, `DOCS_AGGREGATE`, `DESIGN_SYSTEM` it supports
- **THEN** `DESIGN_SYSTEM` MUST mean generating the theme and the components together in one delegate invocation
- **THEN** `PALETTE` MUST mean generating the palette from `.sdds/palette/colors.json`; only the web delegate MUST declare it

#### Scenario: Вызов делегата

- **WHEN** CLI runs a delegate
- **THEN** it MUST pass the capability, the target platform, the workspace paths, an optional absolute output directory, an optional absolute tool override, and passthrough arguments unchanged
- **THEN** the delegate MUST return one of `Completed`, `Failed` with the tool exit code, `ToolchainMissing` with a hint, or `Unsupported`
- **THEN** the delegate MUST NOT receive or forward the project API key

#### Scenario: Проверка toolchain'а

- **WHEN** CLI asks a delegate for `doctor`
- **THEN** the delegate MUST return `Ready` with the executable path and version, `Missing` with a hint, or `Incompatible` with found and required versions
- **THEN** `doctor` MUST NOT generate anything

#### Scenario: Doctor проверяет инструмент из `--tool`

- **WHEN** a command is given `--tool <path>`
- **THEN** CLI MUST pass that path to `doctor`
- **THEN** the delegate MUST check that tool instead of the ones found by toolchain discovery

### Requirement: CLI generate commands

CLI `dsbuilder` SHALL provide `theme generate`, `components generate` and `palette generate` that delegate code generation to the platform tool.

#### Scenario: Команды доступны в help

- **WHEN** developer runs `dsbuilder theme --help`, `dsbuilder components --help` or `dsbuilder palette --help`
- **THEN** help MUST include the `generate` subcommand
- **THEN** help MUST NOT require `.sdds/config.json`, backend services, credentials, or private URLs

#### Scenario: Опции команд генерации

- **WHEN** developer runs `dsbuilder theme generate --help`, `dsbuilder components generate --help` or `dsbuilder palette generate --help`
- **THEN** help MUST include `--platform`, `--output` and `--tool`
- **THEN** arguments after `--` MUST be forwarded to the platform tool unchanged

#### Scenario: Неизвестная платформа отклоняется до чтения проекта

- **WHEN** developer passes `--platform` with a value outside the dictionary
- **THEN** CLI MUST return a deterministic option error listing the supported platforms
- **THEN** CLI MUST NOT read the project config
