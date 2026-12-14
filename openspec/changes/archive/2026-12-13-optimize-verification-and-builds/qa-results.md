# Приёмка выборочного CI: первый контрольный набор

Снимок результатов — 2026-12-11. Это проверка корректности маршрутизации и статусов,
а не парный benchmark ускорения. Контрольные hooks, JUnit sentinel и принудительное
исполнение Test находятся только в QA base, вне PR #229. Во всех полученных
планах `unverified=[]`; diff каждого контрольного PR содержит один путь.

| PR и исходный SHA | План из артефакта GitHub | Фактический результат |
| --- | --- | --- |
| [#232](https://github.com/salute-developers/design-system-builder/pull/232), `dc4ef8e8` | Документация: 0 Kotlin-модулей, продуктовые jobs не выбраны | Все 6 workflows успешны, сборки и анализ продуктовых контуров пропущены |
| [#233](https://github.com/salute-developers/design-system-builder/pull/233), `5057e723` | Изменение `authorization-core`: 21 backend-модуль, включая транзитивный `app`; frontend/JS/IDE не выбраны | Все 6 workflows успешны; backend checks и backend CodeQL исполнены |
| [#234](https://github.com/salute-developers/design-system-builder/pull/234), `a7d47f0e` | `feature-status`, `cli`, `mcp-node`, `mcp-server-core`; delivery выбран, IDE/backend/JS не выбраны | План и исключение IDE корректны; Native release выявил реальную нехватку heap. Исправление прошло в основном PR на `45af05c6`; этот QA SHA его ещё не содержит |
| [#235](https://github.com/salute-developers/design-system-builder/pull/235), `308483c4` | Только JS client; Kotlin/IDE/JS CLI/Figma не выбраны | Все 6 workflows успешны; клиентские проверки и соответствующий CodeQL исполнены |
| [#236](https://github.com/salute-developers/design-system-builder/pull/236), `b0a9054e` | Только `plugins/android-studio`; backend/JS/CLI delivery не выбраны | Все 6 workflows успешны; плагин и его CodeQL проверены без обычной матрицы пяти IDE |
| [#237](https://github.com/salute-developers/design-system-builder/pull/237), `5e5cbc3e` | Тот же dependency-only diff, что backend-контроль; `app` включён транзитивно | Ожидаемый отказ `VerificationQaConsumerTest.downstreamFailureIsExecuted`: `app:test` реально исполнил 48 тестов, 1 упал; общий backend status также отказал |
| [#238](https://github.com/salute-developers/design-system-builder/pull/238), `8b398e3a` | Backend выбран, но QA hook намеренно пропускает `Backend checks` | Strictacode успешен, итоговый gate отказал: `validation: selected=True, result=skipped`. Первоначальный push также проверен отдельным workflow |

Негативный тест одинаков в QA base и head: сам контрольный дефект не входит в
dependency-only diff. Его отказ зависит от заранее заданного имени негативной
ветки. Положительный backend-контроль #233 исполнил тот же sentinel без отказа. Последующие фазы
ошибки планировщика и отмены ещё не входят в этот снимок.

## Время первых запусков

Значения получены из API jobs/steps. Активные runner-минуты — сумма интервалов
от первого реально начавшегося шага до последнего завершённого шага каждого job;
пропущенные jobs не включены. Это обычные минуты, без биллинговых коэффициентов
ОС. Полное время — от создания первого workflow до завершения последнего,
с очередью и межзадачным ожиданием. Оно не равно сумме runner-минут.

| Контрольный PR | Активные runner-минуты | Полное время с очередью, минуты |
| --- | ---: | ---: |
| Документация #232 | 1.23 | 61.07 |
| Backend #233 | 56.28 | 117.92 |
| Frontend #234 (отказ) | 26.80 | 83.93 |
| JS client #235 | 11.55 | 98.27 |
| IDE #236 | 24.65 | 96.53 |

**Эта таблица не доказывает ускорение.** Нет сопоставимых запусков прежнего CI,
кеши не были разделены на холодные/прогретые, frontend завершился отказом.
Сравнивать разные строки между собой как «до/после» нельзя. Очередь в этих
запусках существенно влияет на время ожидания разработчика.

## Другие результаты

- [Полная ручная IDE-матрица](https://github.com/salute-developers/design-system-builder/actions/runs/48553259969)
  на `888b02f4` успешна: одна сборка ZIP, пять целевых IDE, проверка SHA256 и OSR.
- Основной PR на `45af05c6` прошёл backend, frontend, JS, CodeQL и process;
  в frontend успешны Native release, Windows installers и MinIO. Остался отказ
  Compose seed: backend class version 65 (Java 21) запускался на JRE 17 (61).
  Этот прогон не является успешной полной приёмкой реализации.
- Контрольные прогоны выявили две реальные ошибки новой инфраструктуры: слишком
  малую Native heap и неверный JDK по умолчанию в смешанном job. Оба отказа
  остановили итоговый статус, а не дали ложный успех.

## Дальнейшая приёмка

По решению разработчика A/B прежней и новой реализаций отменено и не является
задачей или условием завершения PR. Новые QA PR для сравнительной серии не нужны.
Сохранённые результаты выше остаются функциональными свидетельствами.
Дальше проверяются успешный CI финального SHA, полнота выбранных тестов и
абсолютные бюджеты. Фактическое время, очередь, runner-минуты и стоимость
отложенной IDE-матрицы раскрываются отдельно; коэффициент 2x не требуется.

## Повторный набор после исправлений

QA base обновлена до реализации `c00ff197` (исправления Native heap и JDK),
контрольные PR повторно проверены. У каждого сохранился ровно один контрольный
путь относительно новой base; локально подтверждено отсутствие stale graph.

| PR | Новый SHA | Результат |
| --- | --- | --- |
| #232 | `2ed98d53` | Все workflows успешны |
| #233 | `2d0db541` | Все workflows успешны |
| #234 | `581d2958` | Все workflows успешны, включая Native release и delivery |
| #235 | `850b0254` | Все workflows успешны |
| #236 | `cf4ae1b6` | Все workflows успешны |
| #237 | `6ff54782` | Ожидаемый отказ теста транзитивного потребителя, backend gate отказал |
| #238 | `8e78a317` | Фаза 2: ожидаемый отказ планировщика; все 6 итоговых gates отказали |

В [backend-запуске фазы 2](https://github.com/salute-developers/design-system-builder/actions/runs/48717050140)
зафиксированы `Injected QA planner failure`, exit 42 и `plan did not succeed`.
[Push-контроль](https://github.com/salute-developers/design-system-builder/actions/runs/48717044895)
при этом прошёл. Ветка дефекта, заголовок PR и QA hook позволяют отличить
намеренную ошибку планировщика от ошибки самой реализации. Повторный набор
не является парным benchmark.

## Завершённый контроль отмены

[Ручной QA-запуск 48729490196](https://github.com/salute-developers/design-system-builder/actions/runs/48729490196)
на `9f72ffea032c1a9a7a31782526ebcf926372e3b7` отменён после старта выбранного
Strictacode job. План завершился успешно; Strictacode и Backend checks — cancelled,
итоговый Backend validation — failure, workflow — cancelled. Ложного зелёного
статуса нет. Контроль выполнен в существующей QA-ветке без новых продуктовых
изменений; все тестовые PR #232–#238 закрыты, hooks/дефекты не входят в PR #229.
