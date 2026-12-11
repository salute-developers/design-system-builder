-- Токены подсветки кода `syntax.*` в дизайн-системах, созданных до их появления (change syntax-color-tokens).
--
-- Для каждой не удалённой дизайн-системы с активным черновиком миграция пишет редакции черновика, как приложение:
-- 1. определения токенов сида, имён которых нет ни в одной редакции дизайн-системы (удалённый токен не возвращается);
--    если у дизайн-системы есть группы цветовых токенов — раздел `Syntax` с подгруппой и раскладка по семействам;
-- 2. значения сида во всех темах черновика, которых у темы нет: ссылка на палитру — `palette_id`, литерал — `value`;
--    темы, созданные в черновике, получают основы создания этих значений;
-- 3. ссылки CodeArea `syntax*` → `syntax.default.*` вместо литералов прежнего сида, если значение не меняли.
-- Опубликованные версии не меняются; журнал ведут триггеры с автором `system`. Пути журнала задаёт
-- `ds.changed_paths`, как `SubjectMutationPaths` в приложении. Данные сида вписаны ниже и сверяются тестом
-- с `token-definitions.json`, `token-initial-values.json` и `component-seeds.json`.
SET LOCAL lock_timeout = '5s';

CREATE TEMP TABLE v46_definitions (
    name text PRIMARY KEY,
    display_name text NOT NULL,
    description text NOT NULL,
    enabled boolean NOT NULL
) ON COMMIT DROP;
CREATE TEMP TABLE v46_values (
    name text NOT NULL,
    platform platform NOT NULL,
    mode mode,
    value jsonb,
    palette_type palette_type,
    shade text,
    saturation integer
) ON COMMIT DROP;
CREATE TEMP TABLE v46_palettes (
    type palette_type NOT NULL,
    shade text NOT NULL,
    saturation integer NOT NULL,
    value text NOT NULL
) ON COMMIT DROP;
CREATE TEMP TABLE v46_code_area (prop text PRIMARY KEY, literal text NOT NULL, token text NOT NULL) ON COMMIT DROP;

INSERT INTO v46_definitions (name, display_name, description, enabled) VALUES
    ('syntax.default.yellow', 'syntaxYellow', 'dark syntax default syntaxYellow', true),
    ('syntax.default.yellow-hover', 'syntaxYellowHover', 'dark syntax default syntaxYellowHover', true),
    ('syntax.default.yellow-active', 'syntaxYellowActive', 'dark syntax default syntaxYellowActive', true),
    ('syntax.default.orange', 'syntaxOrange', 'dark syntax default syntaxOrange', true),
    ('syntax.default.orange-hover', 'syntaxOrangeHover', 'dark syntax default syntaxOrangeHover', true),
    ('syntax.default.orange-active', 'syntaxOrangeActive', 'dark syntax default syntaxOrangeActive', true),
    ('syntax.default.pink', 'syntaxPink', 'dark syntax default syntaxPink', true),
    ('syntax.default.pink-hover', 'syntaxPinkHover', 'dark syntax default syntaxPinkHover', true),
    ('syntax.default.pink-active', 'syntaxPinkActive', 'dark syntax default syntaxPinkActive', true),
    ('syntax.default.spring', 'syntaxSpring', 'dark syntax default syntaxSpring', true),
    ('syntax.default.spring-hover', 'syntaxSpringHover', 'dark syntax default syntaxSpringHover', true),
    ('syntax.default.spring-active', 'syntaxSpringActive', 'dark syntax default syntaxSpringActive', true),
    ('syntax.default.sky-blue', 'syntaxSkyBlue', 'dark syntax default syntaxSkyBlue', true),
    ('syntax.default.sky-blue-hover', 'syntaxSkyBlueHover', 'dark syntax default syntaxSkyBlueHover', true),
    ('syntax.default.sky-blue-active', 'syntaxSkyBlueActive', 'dark syntax default syntaxSkyBlueActive', true),
    ('syntax.default.red', 'syntaxRed', 'dark syntax default syntaxRed', true),
    ('syntax.default.red-hover', 'syntaxRedHover', 'dark syntax default syntaxRedHover', true),
    ('syntax.default.red-active', 'syntaxRedActive', 'dark syntax default syntaxRedActive', true),
    ('syntax.on-dark.yellow', 'onDarkSyntaxYellow', 'dark syntax onDark syntaxYellow', true),
    ('syntax.on-dark.yellow-hover', 'onDarkSyntaxYellowHover', 'dark syntax onDark syntaxYellowHover', true),
    ('syntax.on-dark.yellow-active', 'onDarkSyntaxYellowActive', 'dark syntax onDark syntaxYellowActive', true),
    ('syntax.on-dark.orange', 'onDarkSyntaxOrange', 'dark syntax onDark syntaxOrange', true),
    ('syntax.on-dark.orange-hover', 'onDarkSyntaxOrangeHover', 'dark syntax onDark syntaxOrangeHover', true),
    ('syntax.on-dark.orange-active', 'onDarkSyntaxOrangeActive', 'dark syntax onDark syntaxOrangeActive', true),
    ('syntax.on-dark.pink', 'onDarkSyntaxPink', 'dark syntax onDark syntaxPink', true),
    ('syntax.on-dark.pink-hover', 'onDarkSyntaxPinkHover', 'dark syntax onDark syntaxPinkHover', true),
    ('syntax.on-dark.pink-active', 'onDarkSyntaxPinkActive', 'dark syntax onDark syntaxPinkActive', true),
    ('syntax.on-dark.spring', 'onDarkSyntaxSpring', 'dark syntax onDark syntaxSpring', true),
    ('syntax.on-dark.spring-hover', 'onDarkSyntaxSpringHover', 'dark syntax onDark syntaxSpringHover', true),
    ('syntax.on-dark.spring-active', 'onDarkSyntaxSpringActive', 'dark syntax onDark syntaxSpringActive', true),
    ('syntax.on-dark.sky-blue', 'onDarkSyntaxSkyBlue', 'dark syntax onDark syntaxSkyBlue', true),
    ('syntax.on-dark.sky-blue-hover', 'onDarkSyntaxSkyBlueHover', 'dark syntax onDark syntaxSkyBlueHover', true),
    ('syntax.on-dark.sky-blue-active', 'onDarkSyntaxSkyBlueActive', 'dark syntax onDark syntaxSkyBlueActive', true),
    ('syntax.on-dark.red', 'onDarkSyntaxRed', 'dark syntax onDark syntaxRed', true),
    ('syntax.on-dark.red-hover', 'onDarkSyntaxRedHover', 'dark syntax onDark syntaxRedHover', true),
    ('syntax.on-dark.red-active', 'onDarkSyntaxRedActive', 'dark syntax onDark syntaxRedActive', true),
    ('syntax.on-light.yellow', 'onLightSyntaxYellow', 'dark syntax onLight syntaxYellow', true),
    ('syntax.on-light.yellow-hover', 'onLightSyntaxYellowHover', 'dark syntax onLight syntaxYellowHover', true),
    ('syntax.on-light.yellow-active', 'onLightSyntaxYellowActive', 'dark syntax onLight syntaxYellowActive', true),
    ('syntax.on-light.orange', 'onLightSyntaxOrange', 'dark syntax onLight syntaxOrange', true),
    ('syntax.on-light.orange-hover', 'onLightSyntaxOrangeHover', 'dark syntax onLight syntaxOrangeHover', true),
    ('syntax.on-light.orange-active', 'onLightSyntaxOrangeActive', 'dark syntax onLight syntaxOrangeActive', true),
    ('syntax.on-light.pink', 'onLightSyntaxPink', 'dark syntax onLight syntaxPink', true),
    ('syntax.on-light.pink-hover', 'onLightSyntaxPinkHover', 'dark syntax onLight syntaxPinkHover', true),
    ('syntax.on-light.pink-active', 'onLightSyntaxPinkActive', 'dark syntax onLight syntaxPinkActive', true),
    ('syntax.on-light.spring', 'onLightSyntaxSpring', 'dark syntax onLight syntaxSpring', true),
    ('syntax.on-light.spring-hover', 'onLightSyntaxSpringHover', 'dark syntax onLight syntaxSpringHover', true),
    ('syntax.on-light.spring-active', 'onLightSyntaxSpringActive', 'dark syntax onLight syntaxSpringActive', true),
    ('syntax.on-light.sky-blue', 'onLightSyntaxSkyBlue', 'dark syntax onLight syntaxSkyBlue', true),
    ('syntax.on-light.sky-blue-hover', 'onLightSyntaxSkyBlueHover', 'dark syntax onLight syntaxSkyBlueHover', true),
    ('syntax.on-light.sky-blue-active', 'onLightSyntaxSkyBlueActive', 'dark syntax onLight syntaxSkyBlueActive', true),
    ('syntax.on-light.red', 'onLightSyntaxRed', 'dark syntax onLight syntaxRed', true),
    ('syntax.on-light.red-hover', 'onLightSyntaxRedHover', 'dark syntax onLight syntaxRedHover', true),
    ('syntax.on-light.red-active', 'onLightSyntaxRedActive', 'dark syntax onLight syntaxRedActive', true),
    ('syntax.inverse.yellow', 'inverseSyntaxYellow', 'dark syntax inverse syntaxYellow', true),
    ('syntax.inverse.yellow-hover', 'inverseSyntaxYellowHover', 'dark syntax inverse syntaxYellowHover', true),
    ('syntax.inverse.yellow-active', 'inverseSyntaxYellowActive', 'dark syntax inverse syntaxYellowActive', true),
    ('syntax.inverse.orange', 'inverseSyntaxOrange', 'dark syntax inverse syntaxOrange', true),
    ('syntax.inverse.orange-hover', 'inverseSyntaxOrangeHover', 'dark syntax inverse syntaxOrangeHover', true),
    ('syntax.inverse.orange-active', 'inverseSyntaxOrangeActive', 'dark syntax inverse syntaxOrangeActive', true),
    ('syntax.inverse.pink', 'inverseSyntaxPink', 'dark syntax inverse syntaxPink', true),
    ('syntax.inverse.pink-hover', 'inverseSyntaxPinkHover', 'dark syntax inverse syntaxPinkHover', true),
    ('syntax.inverse.pink-active', 'inverseSyntaxPinkActive', 'dark syntax inverse syntaxPinkActive', true),
    ('syntax.inverse.spring', 'inverseSyntaxSpring', 'dark syntax inverse syntaxSpring', true),
    ('syntax.inverse.spring-hover', 'inverseSyntaxSpringHover', 'dark syntax inverse syntaxSpringHover', true),
    ('syntax.inverse.spring-active', 'inverseSyntaxSpringActive', 'dark syntax inverse syntaxSpringActive', true),
    ('syntax.inverse.sky-blue', 'inverseSyntaxSkyBlue', 'dark syntax inverse syntaxSkyBlue', true),
    ('syntax.inverse.sky-blue-hover', 'inverseSyntaxSkyBlueHover', 'dark syntax inverse syntaxSkyBlueHover', true),
    ('syntax.inverse.sky-blue-active', 'inverseSyntaxSkyBlueActive', 'dark syntax inverse syntaxSkyBlueActive', true),
    ('syntax.inverse.red', 'inverseSyntaxRed', 'dark syntax inverse syntaxRed', true),
    ('syntax.inverse.red-hover', 'inverseSyntaxRedHover', 'dark syntax inverse syntaxRedHover', true),
    ('syntax.inverse.red-active', 'inverseSyntaxRedActive', 'dark syntax inverse syntaxRedActive', true);

INSERT INTO v46_values (name, platform, mode, value, palette_type, shade, saturation) VALUES
    ('syntax.default.yellow', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.default.yellow-hover', 'web'::platform, 'dark'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow-active', 'web'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.default.orange-hover', 'web'::platform, 'dark'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-active', 'web'::platform, 'dark'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.default.pink-hover', 'web'::platform, 'dark'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-active', 'web'::platform, 'dark'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.default.spring-hover', 'web'::platform, 'dark'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-active', 'web'::platform, 'dark'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.default.sky-blue-hover', 'web'::platform, 'dark'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-active', 'web'::platform, 'dark'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.default.red-hover', 'web'::platform, 'dark'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-active', 'web'::platform, 'dark'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-dark.yellow-hover', 'web'::platform, 'dark'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow-active', 'web'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.on-dark.orange-hover', 'web'::platform, 'dark'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange-active', 'web'::platform, 'dark'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.on-dark.pink-hover', 'web'::platform, 'dark'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink-active', 'web'::platform, 'dark'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.on-dark.spring-hover', 'web'::platform, 'dark'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring-active', 'web'::platform, 'dark'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.on-dark.sky-blue-hover', 'web'::platform, 'dark'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue-active', 'web'::platform, 'dark'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.on-dark.red-hover', 'web'::platform, 'dark'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red-active', 'web'::platform, 'dark'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-light.yellow-hover', 'web'::platform, 'dark'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow-active', 'web'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.on-light.orange-hover', 'web'::platform, 'dark'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange-active', 'web'::platform, 'dark'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.on-light.pink-hover', 'web'::platform, 'dark'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink-active', 'web'::platform, 'dark'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.on-light.spring-hover', 'web'::platform, 'dark'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring-active', 'web'::platform, 'dark'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.on-light.sky-blue-hover', 'web'::platform, 'dark'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue-active', 'web'::platform, 'dark'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-light.red-hover', 'web'::platform, 'dark'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red-active', 'web'::platform, 'dark'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.inverse.yellow-hover', 'web'::platform, 'dark'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow-active', 'web'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.inverse.orange-hover', 'web'::platform, 'dark'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-active', 'web'::platform, 'dark'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.inverse.pink-hover', 'web'::platform, 'dark'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-active', 'web'::platform, 'dark'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.inverse.spring-hover', 'web'::platform, 'dark'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-active', 'web'::platform, 'dark'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.inverse.sky-blue-hover', 'web'::platform, 'dark'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-active', 'web'::platform, 'dark'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red', 'web'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.inverse.red-hover', 'web'::platform, 'dark'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-active', 'web'::platform, 'dark'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.default.yellow-hover', 'web'::platform, 'light'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow-active', 'web'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-hover', 'web'::platform, 'light'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-active', 'web'::platform, 'light'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-hover', 'web'::platform, 'light'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-active', 'web'::platform, 'light'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-hover', 'web'::platform, 'light'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-active', 'web'::platform, 'light'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-hover', 'web'::platform, 'light'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-active', 'web'::platform, 'light'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-hover', 'web'::platform, 'light'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-active', 'web'::platform, 'light'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.default.pink', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.default.spring', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.default.sky-blue', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.default.red', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-dark.yellow', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-dark.yellow-hover', 'web'::platform, 'light'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow-active', 'web'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.on-dark.orange-hover', 'web'::platform, 'light'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange-active', 'web'::platform, 'light'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.on-dark.pink-hover', 'web'::platform, 'light'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink-active', 'web'::platform, 'light'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.on-dark.spring-hover', 'web'::platform, 'light'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring-active', 'web'::platform, 'light'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.on-dark.sky-blue-hover', 'web'::platform, 'light'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue-active', 'web'::platform, 'light'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.on-dark.red-hover', 'web'::platform, 'light'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red-active', 'web'::platform, 'light'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-light.yellow-hover', 'web'::platform, 'light'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow-active', 'web'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.on-light.orange-hover', 'web'::platform, 'light'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange-active', 'web'::platform, 'light'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.on-light.pink-hover', 'web'::platform, 'light'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink-active', 'web'::platform, 'light'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.on-light.spring-hover', 'web'::platform, 'light'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring-active', 'web'::platform, 'light'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.on-light.sky-blue-hover', 'web'::platform, 'light'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue-active', 'web'::platform, 'light'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-light.red-hover', 'web'::platform, 'light'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red-active', 'web'::platform, 'light'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.inverse.yellow-hover', 'web'::platform, 'light'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow-active', 'web'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-hover', 'web'::platform, 'light'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-active', 'web'::platform, 'light'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-hover', 'web'::platform, 'light'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-active', 'web'::platform, 'light'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-hover', 'web'::platform, 'light'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-active', 'web'::platform, 'light'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-hover', 'web'::platform, 'light'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-active', 'web'::platform, 'light'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-hover', 'web'::platform, 'light'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-active', 'web'::platform, 'light'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.inverse.pink', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.inverse.spring', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.inverse.sky-blue', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.inverse.red', 'web'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.default.yellow', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.default.yellow-hover', 'android'::platform, 'dark'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow-active', 'android'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.default.orange-hover', 'android'::platform, 'dark'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-active', 'android'::platform, 'dark'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.default.pink-hover', 'android'::platform, 'dark'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-active', 'android'::platform, 'dark'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.default.spring-hover', 'android'::platform, 'dark'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-active', 'android'::platform, 'dark'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.default.sky-blue-hover', 'android'::platform, 'dark'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-active', 'android'::platform, 'dark'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.default.red-hover', 'android'::platform, 'dark'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-active', 'android'::platform, 'dark'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-dark.yellow-hover', 'android'::platform, 'dark'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow-active', 'android'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.on-dark.orange-hover', 'android'::platform, 'dark'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange-active', 'android'::platform, 'dark'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.on-dark.pink-hover', 'android'::platform, 'dark'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink-active', 'android'::platform, 'dark'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.on-dark.spring-hover', 'android'::platform, 'dark'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring-active', 'android'::platform, 'dark'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.on-dark.sky-blue-hover', 'android'::platform, 'dark'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue-active', 'android'::platform, 'dark'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.on-dark.red-hover', 'android'::platform, 'dark'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red-active', 'android'::platform, 'dark'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-light.yellow-hover', 'android'::platform, 'dark'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow-active', 'android'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.on-light.orange-hover', 'android'::platform, 'dark'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange-active', 'android'::platform, 'dark'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.on-light.pink-hover', 'android'::platform, 'dark'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink-active', 'android'::platform, 'dark'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.on-light.spring-hover', 'android'::platform, 'dark'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring-active', 'android'::platform, 'dark'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.on-light.sky-blue-hover', 'android'::platform, 'dark'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue-active', 'android'::platform, 'dark'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-light.red-hover', 'android'::platform, 'dark'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red-active', 'android'::platform, 'dark'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.inverse.yellow-hover', 'android'::platform, 'dark'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow-active', 'android'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.inverse.orange-hover', 'android'::platform, 'dark'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-active', 'android'::platform, 'dark'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.inverse.pink-hover', 'android'::platform, 'dark'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-active', 'android'::platform, 'dark'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.inverse.spring-hover', 'android'::platform, 'dark'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-active', 'android'::platform, 'dark'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.inverse.sky-blue-hover', 'android'::platform, 'dark'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-active', 'android'::platform, 'dark'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red', 'android'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.inverse.red-hover', 'android'::platform, 'dark'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-active', 'android'::platform, 'dark'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.default.yellow-hover', 'android'::platform, 'light'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow-active', 'android'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-hover', 'android'::platform, 'light'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-active', 'android'::platform, 'light'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-hover', 'android'::platform, 'light'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-active', 'android'::platform, 'light'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-hover', 'android'::platform, 'light'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-active', 'android'::platform, 'light'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-hover', 'android'::platform, 'light'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-active', 'android'::platform, 'light'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-hover', 'android'::platform, 'light'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-active', 'android'::platform, 'light'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.default.pink', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.default.spring', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.default.sky-blue', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.default.red', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-dark.yellow', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-dark.yellow-hover', 'android'::platform, 'light'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow-active', 'android'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.on-dark.orange-hover', 'android'::platform, 'light'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange-active', 'android'::platform, 'light'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.on-dark.pink-hover', 'android'::platform, 'light'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink-active', 'android'::platform, 'light'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.on-dark.spring-hover', 'android'::platform, 'light'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring-active', 'android'::platform, 'light'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.on-dark.sky-blue-hover', 'android'::platform, 'light'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue-active', 'android'::platform, 'light'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.on-dark.red-hover', 'android'::platform, 'light'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red-active', 'android'::platform, 'light'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-light.yellow-hover', 'android'::platform, 'light'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow-active', 'android'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.on-light.orange-hover', 'android'::platform, 'light'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange-active', 'android'::platform, 'light'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.on-light.pink-hover', 'android'::platform, 'light'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink-active', 'android'::platform, 'light'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.on-light.spring-hover', 'android'::platform, 'light'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring-active', 'android'::platform, 'light'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.on-light.sky-blue-hover', 'android'::platform, 'light'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue-active', 'android'::platform, 'light'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-light.red-hover', 'android'::platform, 'light'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red-active', 'android'::platform, 'light'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.inverse.yellow-hover', 'android'::platform, 'light'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow-active', 'android'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-hover', 'android'::platform, 'light'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-active', 'android'::platform, 'light'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-hover', 'android'::platform, 'light'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-active', 'android'::platform, 'light'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-hover', 'android'::platform, 'light'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-active', 'android'::platform, 'light'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-hover', 'android'::platform, 'light'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-active', 'android'::platform, 'light'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-hover', 'android'::platform, 'light'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-active', 'android'::platform, 'light'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.inverse.pink', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.inverse.spring', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.inverse.sky-blue', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.inverse.red', 'android'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.default.yellow', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.default.yellow-hover', 'ios'::platform, 'dark'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow-active', 'ios'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.default.orange-hover', 'ios'::platform, 'dark'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-active', 'ios'::platform, 'dark'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.default.pink-hover', 'ios'::platform, 'dark'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-active', 'ios'::platform, 'dark'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.default.spring-hover', 'ios'::platform, 'dark'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-active', 'ios'::platform, 'dark'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.default.sky-blue-hover', 'ios'::platform, 'dark'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-active', 'ios'::platform, 'dark'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.default.red-hover', 'ios'::platform, 'dark'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-active', 'ios'::platform, 'dark'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-dark.yellow-hover', 'ios'::platform, 'dark'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow-active', 'ios'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.on-dark.orange-hover', 'ios'::platform, 'dark'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange-active', 'ios'::platform, 'dark'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.on-dark.pink-hover', 'ios'::platform, 'dark'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink-active', 'ios'::platform, 'dark'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.on-dark.spring-hover', 'ios'::platform, 'dark'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring-active', 'ios'::platform, 'dark'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.on-dark.sky-blue-hover', 'ios'::platform, 'dark'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue-active', 'ios'::platform, 'dark'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.on-dark.red-hover', 'ios'::platform, 'dark'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red-active', 'ios'::platform, 'dark'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-light.yellow-hover', 'ios'::platform, 'dark'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow-active', 'ios'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.on-light.orange-hover', 'ios'::platform, 'dark'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange-active', 'ios'::platform, 'dark'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.on-light.pink-hover', 'ios'::platform, 'dark'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink-active', 'ios'::platform, 'dark'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.on-light.spring-hover', 'ios'::platform, 'dark'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring-active', 'ios'::platform, 'dark'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.on-light.sky-blue-hover', 'ios'::platform, 'dark'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue-active', 'ios'::platform, 'dark'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-light.red-hover', 'ios'::platform, 'dark'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red-active', 'ios'::platform, 'dark'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.inverse.yellow-hover', 'ios'::platform, 'dark'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow-active', 'ios'::platform, 'dark'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.inverse.orange-hover', 'ios'::platform, 'dark'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-active', 'ios'::platform, 'dark'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.inverse.pink-hover', 'ios'::platform, 'dark'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-active', 'ios'::platform, 'dark'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.inverse.spring-hover', 'ios'::platform, 'dark'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-active', 'ios'::platform, 'dark'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.inverse.sky-blue-hover', 'ios'::platform, 'dark'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-active', 'ios'::platform, 'dark'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red', 'ios'::platform, 'dark'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.inverse.red-hover', 'ios'::platform, 'dark'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-active', 'ios'::platform, 'dark'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.default.yellow-hover', 'ios'::platform, 'light'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.yellow-active', 'ios'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-hover', 'ios'::platform, 'light'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange-active', 'ios'::platform, 'light'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-hover', 'ios'::platform, 'light'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.pink-active', 'ios'::platform, 'light'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-hover', 'ios'::platform, 'light'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.spring-active', 'ios'::platform, 'light'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-hover', 'ios'::platform, 'light'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.sky-blue-active', 'ios'::platform, 'light'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-hover', 'ios'::platform, 'light'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.red-active', 'ios'::platform, 'light'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.default.orange', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.default.pink', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.default.spring', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.default.sky-blue', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.default.red', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-dark.yellow', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-dark.yellow-hover', 'ios'::platform, 'light'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.yellow-active', 'ios'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.on-dark.orange-hover', 'ios'::platform, 'light'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.orange-active', 'ios'::platform, 'light'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.on-dark.pink-hover', 'ios'::platform, 'light'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.pink-active', 'ios'::platform, 'light'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.on-dark.spring-hover', 'ios'::platform, 'light'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.spring-active', 'ios'::platform, 'light'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.on-dark.sky-blue-hover', 'ios'::platform, 'light'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.sky-blue-active', 'ios'::platform, 'light'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 300),
    ('syntax.on-dark.red-hover', 'ios'::platform, 'light'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-dark.red-active', 'ios'::platform, 'light'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.on-light.yellow-hover', 'ios'::platform, 'light'::mode, '["#F8CB72FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.yellow-active', 'ios'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 800),
    ('syntax.on-light.orange-hover', 'ios'::platform, 'light'::mode, '["#B14B10FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.orange-active', 'ios'::platform, 'light'::mode, '["#5D2809FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 800),
    ('syntax.on-light.pink-hover', 'ios'::platform, 'light'::mode, '["#CB105BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.pink-active', 'ios'::platform, 'light'::mode, '["#760A35FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 500),
    ('syntax.on-light.spring-hover', 'ios'::platform, 'light'::mode, '["#82C507FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.spring-active', 'ios'::platform, 'light'::mode, '["#486C04FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 500),
    ('syntax.on-light.sky-blue-hover', 'ios'::platform, 'light'::mode, '["#05B9EBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.sky-blue-active', 'ios'::platform, 'light'::mode, '["#037291FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 400),
    ('syntax.on-light.red-hover', 'ios'::platform, 'light'::mode, '["#FF8F9AFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.on-light.red-active', 'ios'::platform, 'light'::mode, '["#FF142CFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'amber', 300),
    ('syntax.inverse.yellow-hover', 'ios'::platform, 'light'::mode, '["#F7C45FFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.yellow-active', 'ios'::platform, 'light'::mode, '["#DA950BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-hover', 'ios'::platform, 'light'::mode, '["#FFE8DBFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange-active', 'ios'::platform, 'light'::mode, '["#FF9F6BFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-hover', 'ios'::platform, 'light'::mode, '["#FF99C2FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.pink-active', 'ios'::platform, 'light'::mode, '["#FF297EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-hover', 'ios'::platform, 'light'::mode, '["#E2FDAFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.spring-active', 'ios'::platform, 'light'::mode, '["#BAFB41FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-hover', 'ios'::platform, 'light'::mode, '["#DBF7FFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.sky-blue-active', 'ios'::platform, 'light'::mode, '["#6BDFFFFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-hover', 'ios'::platform, 'light'::mode, '["#FFE0E3FF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.red-active', 'ios'::platform, 'light'::mode, '["#FF707EFF"]'::jsonb, NULL, NULL, NULL),
    ('syntax.inverse.orange', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'orange', 250),
    ('syntax.inverse.pink', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'pink', 400),
    ('syntax.inverse.spring', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'spring', 150),
    ('syntax.inverse.sky-blue', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'skyBlue', 200),
    ('syntax.inverse.red', 'ios'::platform, 'light'::mode, NULL, 'general'::palette_type, 'red', 300);

INSERT INTO v46_palettes (type, shade, saturation, value) VALUES
    ('general'::palette_type, 'amber', 300, '#F3A912'),
    ('general'::palette_type, 'orange', 250, '#FFB38A'),
    ('general'::palette_type, 'orange', 800, '#85380C'),
    ('general'::palette_type, 'pink', 400, '#FF4791'),
    ('general'::palette_type, 'pink', 800, '#9B0D46'),
    ('general'::palette_type, 'red', 300, '#FF8F9A'),
    ('general'::palette_type, 'red', 400, '#FF3D51'),
    ('general'::palette_type, 'skyBlue', 200, '#8AE6FF'),
    ('general'::palette_type, 'skyBlue', 500, '#0492B9'),
    ('general'::palette_type, 'spring', 150, '#C5FC5F'),
    ('general'::palette_type, 'spring', 500, '#629405');

INSERT INTO v46_code_area (prop, literal, token) VALUES
    ('syntaxYellow', '#F3A912', 'syntax.default.yellow'),
    ('syntaxOrange', '#FFB38A', 'syntax.default.orange'),
    ('syntaxPink', '#FF4791', 'syntax.default.pink'),
    ('syntaxSpring', '#C5FC5F', 'syntax.default.spring'),
    ('syntaxSkyBlue', '#8AE6FF', 'syntax.default.sky-blue'),
    ('syntaxRed', '#FF8F9A', 'syntax.default.red');

-- Исключительная блокировка публикации каждой дизайн-системы с черновиком, в одном порядке, как у приложения. Черновики
-- определяются уже под блокировкой: при поэтапной выкладке прежний экземпляр мог опубликовать черновик раньше.
CREATE TEMP TABLE v46_locked ON COMMIT DROP AS
SELECT DISTINCT design_system_id AS ds FROM design_system_versions WHERE status = 'draft';
DO $$
DECLARE
    locked record;
BEGIN
    FOR locked IN SELECT ds FROM v46_locked ORDER BY ds LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended(locked.ds::text, 684313));
    END LOOP;
END
$$;

CREATE TEMP TABLE v46_drafts ON COMMIT DROP AS
SELECT boundary.design_system_id AS ds, boundary.id AS ver, boundary.sequence_number AS seq
FROM design_system_versions boundary
WHERE boundary.status = 'draft'
  AND boundary.design_system_id IN (SELECT ds FROM v46_locked)
  AND NOT COALESCE((
      SELECT revision.deleted FROM design_system_revisions revision
      WHERE revision.design_system_id = boundary.design_system_id
        AND revision.version_sequence_number <= boundary.sequence_number
      ORDER BY revision.version_sequence_number DESC LIMIT 1
  ), true);

CREATE TEMP TABLE v46_missing (token_id uuid, name text, family text) ON COMMIT DROP;
CREATE TEMP TABLE v46_groups (group_id uuid, parent_id uuid, code text, label text, position integer) ON COMMIT DROP;
CREATE TEMP TABLE v46_new_values (
    id uuid, tenant_id uuid, token_id uuid, platform platform, mode mode, palette_id uuid, value jsonb
) ON COMMIT DROP;
CREATE TEMP TABLE v46_bindings (
    kind text, id uuid, token_id uuid, alpha text, adjustment text, position integer, state_set_id uuid
) ON COMMIT DROP;

DO $$
DECLARE
    draft record;
    section uuid;
    child uuid;
    empty_states constant uuid := '00000000-0000-4000-8000-0000000000ff';
BEGIN

    -- Строки глобальной палитры, на которые ссылаются значения сида; на пустой базе ничего не пишется.
    IF EXISTS (SELECT 1 FROM v46_drafts) THEN
        INSERT INTO palette (type, shade, saturation, value)
        SELECT p.type, p.shade, p.saturation, p.value FROM v46_palettes p
        WHERE NOT EXISTS (
            SELECT 1 FROM palette existing
            WHERE existing.type = p.type AND existing.shade = p.shade AND existing.saturation = p.saturation
        );
    END IF;

    FOR draft IN SELECT * FROM v46_drafts ORDER BY ds LOOP
        -- 1. Токены.
        DELETE FROM v46_missing;
        INSERT INTO v46_missing
        SELECT gen_random_uuid(), definition.name,
               regexp_replace(regexp_replace(definition.name, '^.*\.', ''), '-(hover|active)$', '')
        FROM v46_definitions definition
        WHERE NOT EXISTS (
            SELECT 1 FROM token_revisions revision
            WHERE revision.design_system_id = draft.ds AND revision.name = definition.name
        );

        child := NULL;
        IF EXISTS (SELECT 1 FROM v46_missing) THEN
            DELETE FROM v46_groups;
            INSERT INTO v46_groups
            SELECT latest.group_id, latest.parent_id, latest.code, latest.label, latest.position
            FROM token_groups grp
            JOIN LATERAL (
                SELECT * FROM token_group_revisions revision
                WHERE revision.group_id = grp.id AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE grp.design_system_id = draft.ds AND grp.kind = 'color';

            IF EXISTS (SELECT 1 FROM v46_groups) THEN
                SELECT group_id INTO section FROM v46_groups
                WHERE parent_id IS NULL AND (code = 'syntax' OR lower(label) = 'syntax')
                ORDER BY (code = 'syntax') DESC NULLS LAST LIMIT 1;
                IF section IS NULL THEN
                    section := gen_random_uuid();
                    INSERT INTO token_groups (id, design_system_id, kind) VALUES (section, draft.ds, 'color');
                    PERFORM set_config('ds.changed_paths', '/', true);
                    INSERT INTO token_group_revisions (
                        group_id, design_system_id, design_system_version_id, version_sequence_number,
                        parent_id, code, label, position
                    ) VALUES (
                        section, draft.ds, draft.ver, draft.seq, NULL, 'syntax', 'Syntax',
                        COALESCE((SELECT max(position) FROM v46_groups WHERE parent_id IS NULL), -1) + 1
                    );
                END IF;
                SELECT group_id INTO child FROM v46_groups WHERE parent_id = section
                ORDER BY (lower(label) = 'default') DESC NULLS LAST, position LIMIT 1;
                IF child IS NULL THEN
                    child := gen_random_uuid();
                    INSERT INTO token_groups (id, design_system_id, kind) VALUES (child, draft.ds, 'color');
                    PERFORM set_config('ds.changed_paths', '/', true);
                    INSERT INTO token_group_revisions (
                        group_id, design_system_id, design_system_version_id, version_sequence_number,
                        parent_id, code, label, position
                    ) VALUES (child, draft.ds, draft.ver, draft.seq, section, NULL, 'Default', 0);
                END IF;
            END IF;

            INSERT INTO tokens (id, design_system_id) SELECT token_id, draft.ds FROM v46_missing;
            PERFORM set_config('ds.changed_paths', '/', true);
            -- Семейства, которые в подгруппе уже есть, сохраняют позицию; новые идут после них по имени.
            WITH placed AS (
                SELECT regexp_replace(regexp_replace(latest.name, '^.*\.', ''), '-(hover|active)$', '') AS family,
                       max(latest.position) AS position
                FROM tokens token
                JOIN LATERAL (
                    SELECT * FROM token_revisions revision
                    WHERE revision.token_id = token.id AND revision.version_sequence_number <= draft.seq
                    ORDER BY revision.version_sequence_number DESC LIMIT 1
                ) latest ON NOT latest.deleted
                WHERE token.design_system_id = draft.ds AND child IS NOT NULL AND latest.group_id = child
                GROUP BY 1
            ), added AS (
                SELECT family,
                       (SELECT COALESCE(max(position), -1) FROM placed)
                           + row_number() OVER (ORDER BY family COLLATE "C") AS position
                FROM (SELECT DISTINCT family FROM v46_missing WHERE family NOT IN (SELECT family FROM placed)) fresh
            ), positions AS (
                SELECT family, position FROM placed UNION ALL SELECT family, position FROM added
            )
            INSERT INTO token_revisions (
                token_id, design_system_id, design_system_version_id, version_sequence_number,
                name, type, display_name, description, enabled, group_id, position, deleted
            )
            SELECT missing.token_id, draft.ds, draft.ver, draft.seq, missing.name, 'color',
                   definition.display_name, definition.description, definition.enabled, child,
                   CASE WHEN child IS NULL THEN 0 ELSE COALESCE(positions.position, 0) END, false
            FROM v46_missing missing
            JOIN v46_definitions definition ON definition.name = missing.name
            LEFT JOIN positions ON positions.family = missing.family;
        END IF;

        -- 2. Значения тем.
        DELETE FROM v46_new_values;
        WITH tokens_by_name AS (
            SELECT latest.name, token.id
            FROM tokens token
            JOIN LATERAL (
                SELECT * FROM token_revisions revision
                WHERE revision.token_id = token.id AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE token.design_system_id = draft.ds AND latest.name LIKE 'syntax.%'
        ), themes AS (
            SELECT tenant.id
            FROM tenants tenant
            JOIN LATERAL (
                SELECT revision.deleted FROM tenant_revisions revision
                WHERE revision.tenant_id = tenant.id AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE tenant.design_system_id = draft.ds
        )
        INSERT INTO v46_new_values
        SELECT gen_random_uuid(), theme.id, token.id, seed.platform, seed.mode, palette.id,
               CASE WHEN seed.palette_type IS NULL THEN seed.value ELSE 'null'::jsonb END
        FROM themes theme
        CROSS JOIN v46_values seed
        JOIN tokens_by_name token ON token.name = seed.name
        LEFT JOIN palette ON palette.type = seed.palette_type AND palette.shade = seed.shade
                         AND palette.saturation = seed.saturation
        WHERE NOT EXISTS (
            SELECT 1 FROM token_values existing
            WHERE existing.tenant_id = theme.id AND existing.token_id = token.id
              AND existing.platform IS NOT DISTINCT FROM seed.platform
              AND existing.mode IS NOT DISTINCT FROM seed.mode
        );

        IF EXISTS (SELECT 1 FROM v46_new_values) THEN
            INSERT INTO token_values (id, token_id, tenant_id, platform, mode, design_system_id)
            SELECT id, token_id, tenant_id, platform, mode, draft.ds FROM v46_new_values;
            PERFORM set_config('ds.changed_paths', '/', true);
            INSERT INTO token_value_revisions (
                token_value_id, design_system_id, design_system_version_id, version_sequence_number,
                palette_id, value, overridden, detached, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, palette_id, value, false, false, false FROM v46_new_values;
            -- Тема создана в этом черновике (редакций до него нет): журнал сравнивает её значения с основами
            -- создания, а не с публикацией.
            INSERT INTO token_value_creation_baselines (
                design_system_version_id, token_value_id, design_system_id, palette_id, value, overridden, detached
            )
            SELECT draft.ver, fresh.id, draft.ds, fresh.palette_id, fresh.value, false, false
            FROM v46_new_values fresh
            WHERE NOT EXISTS (
                SELECT 1 FROM tenant_revisions revision
                WHERE revision.tenant_id = fresh.tenant_id AND revision.version_sequence_number < draft.seq
            )
            ON CONFLICT DO NOTHING;
        END IF;

        -- 3. Ссылки CodeArea на токены вместо нетронутых литералов прежнего сида.
        DELETE FROM v46_bindings;
        WITH syntax_tokens AS (
            SELECT latest.name, token.id
            FROM tokens token
            JOIN LATERAL (
                SELECT * FROM token_revisions revision
                WHERE revision.token_id = token.id AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE token.design_system_id = draft.ds AND latest.name LIKE 'syntax.default.%'
        ), props AS (
            SELECT property.id, seed.literal, seed.token
            FROM properties property
            JOIN components component ON component.id = property.component_id
            JOIN v46_code_area seed ON seed.prop = property.name
            WHERE component.name = 'CodeArea' AND component.platform = 'web'
              -- CodeArea не удалён из дизайн-системы: его конфигурации остаются, но связь помечена удалённой.
              AND EXISTS (
                  SELECT 1 FROM design_system_components link
                  JOIN LATERAL (
                      SELECT revision.deleted FROM design_system_component_revisions revision
                      WHERE revision.design_system_component_id = link.id
                        AND revision.version_sequence_number <= draft.seq
                      ORDER BY revision.version_sequence_number DESC LIMIT 1
                  ) link_latest ON NOT link_latest.deleted
                  WHERE link.design_system_id = draft.ds AND link.component_id = component.id
              )
        ), variation_rows AS (
            SELECT entity.id, entity.appearance_id, entity.style_id, entity.property_id, latest.*
            FROM variation_property_values entity
            JOIN LATERAL (
                SELECT revision.token_id, revision.value, revision.alpha, revision.adjustment,
                       revision.position, revision.state_set_id, revision.deleted
                FROM variation_property_value_revisions revision
                WHERE revision.variation_property_value_id = entity.id
                  AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE entity.design_system_id = draft.ds AND entity.property_id IN (SELECT id FROM props)
        ), invariant_rows AS (
            SELECT entity.id, entity.appearance_id, entity.property_id, latest.*
            FROM invariant_property_values entity
            JOIN LATERAL (
                SELECT revision.token_id, revision.value, revision.alpha, revision.adjustment,
                       revision.position, revision.state_set_id, revision.deleted
                FROM invariant_property_value_revisions revision
                WHERE revision.invariant_property_value_id = entity.id
                  AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE entity.design_system_id = draft.ds AND entity.property_id IN (SELECT id FROM props)
        )
        INSERT INTO v46_bindings
        SELECT 'variation', cur.id, token.id, cur.alpha, cur.adjustment, cur.position, cur.state_set_id
        FROM variation_rows cur
        JOIN props ON props.id = cur.property_id
        JOIN syntax_tokens token ON token.name = props.token
        WHERE cur.state_set_id = empty_states AND cur.token_id IS NULL AND cur.alpha IS NULL
          AND cur.adjustment IS NULL
          AND regexp_replace(upper(trim(cur.value)), '^(#[0-9A-F]{6})FF$', '\1') = upper(props.literal)
          AND NOT EXISTS (
              SELECT 1 FROM variation_rows sibling
              WHERE sibling.appearance_id = cur.appearance_id AND sibling.style_id = cur.style_id
                AND sibling.property_id = cur.property_id AND sibling.state_set_id <> empty_states
          )
          AND NOT EXISTS (
              SELECT 1 FROM variation_platform_param_adjustments adjustment
              JOIN LATERAL (
                  SELECT revision.deleted FROM variation_platform_param_adjustment_revisions revision
                  WHERE revision.variation_platform_param_adjustment_id = adjustment.id
                    AND revision.version_sequence_number <= draft.seq
                  ORDER BY revision.version_sequence_number DESC LIMIT 1
              ) latest ON NOT latest.deleted
              WHERE adjustment.vpv_id = cur.id
          )
        UNION ALL
        SELECT 'invariant', cur.id, token.id, cur.alpha, cur.adjustment, cur.position, cur.state_set_id
        FROM invariant_rows cur
        JOIN props ON props.id = cur.property_id
        JOIN syntax_tokens token ON token.name = props.token
        WHERE cur.state_set_id = empty_states AND cur.token_id IS NULL AND cur.alpha IS NULL
          AND cur.adjustment IS NULL
          AND regexp_replace(upper(trim(cur.value)), '^(#[0-9A-F]{6})FF$', '\1') = upper(props.literal)
          AND NOT EXISTS (
              SELECT 1 FROM invariant_rows sibling
              WHERE sibling.appearance_id = cur.appearance_id AND sibling.property_id = cur.property_id
                AND sibling.state_set_id <> empty_states
          )
          AND NOT EXISTS (
              SELECT 1 FROM invariant_platform_param_adjustments adjustment
              JOIN LATERAL (
                  SELECT revision.deleted FROM invariant_platform_param_adjustment_revisions revision
                  WHERE revision.invariant_platform_param_adjustment_id = adjustment.id
                    AND revision.version_sequence_number <= draft.seq
                  ORDER BY revision.version_sequence_number DESC LIMIT 1
              ) latest ON NOT latest.deleted
              WHERE adjustment.ipv_id = cur.id
          );

        IF EXISTS (SELECT 1 FROM v46_bindings) THEN
            DELETE FROM variation_property_value_revisions
            WHERE design_system_version_id = draft.ver
              AND variation_property_value_id IN (SELECT id FROM v46_bindings WHERE kind = 'variation');
            DELETE FROM invariant_property_value_revisions
            WHERE design_system_version_id = draft.ver
              AND invariant_property_value_id IN (SELECT id FROM v46_bindings WHERE kind = 'invariant');
            PERFORM set_config('ds.changed_paths', '/token_id,/value', true);
            INSERT INTO variation_property_value_revisions (
                variation_property_value_id, design_system_id, design_system_version_id, version_sequence_number,
                token_id, value, alpha, adjustment, position, state_set_id, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, token_id, NULL, alpha, adjustment, position, state_set_id, false
            FROM v46_bindings WHERE kind = 'variation';
            INSERT INTO invariant_property_value_revisions (
                invariant_property_value_id, design_system_id, design_system_version_id, version_sequence_number,
                token_id, value, alpha, adjustment, position, state_set_id, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, token_id, NULL, alpha, adjustment, position, state_set_id, false
            FROM v46_bindings WHERE kind = 'invariant';
        END IF;
        PERFORM set_config('ds.changed_paths', '', true);
    END LOOP;
END
$$;
