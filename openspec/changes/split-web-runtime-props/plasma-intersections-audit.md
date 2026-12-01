# Обход `intersections` в пакетах plasma (задача 1.1)

Обход: `grep -rl 'intersections:' packages` по исходникам (без `node_modules`, `dist`) — 55 файлов
конфигов. Для каждого компонента сверены ключи пересечений с пропсами, которые раскладка ядра передаёт
корневому элементу (`<Root ...>`).

## Пересечения, где корень получает тот же проп

Ключи передаются корню как есть, сопоставление по пропсам компонента ничего не меняет:

- `Note` (`size`, `orientation`) — 15 пакетов;
- `Steps` (`view`, `itemView`) — 15 пакетов;
- `RatingInput` (`size`, `iconSize`) — 9 пакетов;
- sdds-os: `Button`, `IconButton`, `EmbedIconButton`, `LinkButton`, `Chip`, `Checkbox`, `Radiobox`,
  `Switch` (`view`, `disabled`);
- sdds-finai: `ButtonGroup` (`gap`, `shape`), `Select` и `Select.clear`, `Combobox` (`chipView`,
  `disabled`).

## Пересечения, где корень получает значение, вычисленное раскладкой

- **sdds-insol-next `Tabs` (горизонтальные и вертикальные, `segment`)**: `{ size, pilled: false }`.
  Раскладка подставляет корню `pilled = false` по умолчанию, в пропсах компонента и в `defaults`
  `pilled` нет. Сопоставление только по пропсам компонента выключило бы эти пересечения у вкладок без
  `pilled`.
- **sdds-platform-ai `Progress`**: `{ size: 'm', valuePlacement: 'top' }`. `valuePlacement` — не
  вариация; корень получает `resolvedValuePlacement` (при подписи сверху — `top`, даже если проп
  `valuePlacement` не задан). Сопоставление только по пропсам компонента выключило бы пересечение у
  прогресса с подписью сверху.
- **sdds-insol-next `Slider`** (двойной): `{ size, pointerSize: 'none' }`. Двойной слайдер передаёт
  корню `pointerSize = 'small'` вместо `none`. По пропсам компонента дополнительно срабатывает
  пересечение с `none`; оно задаёт только `currentValueTopOffset`, который читает лишь одиночный
  слайдер (`Single.styles.ts`), поэтому видимого изменения нет.

## Решение для движка

Из-за `Tabs` и `Progress` движок сопоставляет пересечение **и** с пропсами корня, **и** с пропсами
компонента, сведёнными с `defaults` (контекст отдельный на каждый конфиг): пересечение срабатывает,
если совпал любой из двух наборов. Всё, что срабатывало раньше, срабатывает и теперь; новое
срабатывание — только когда раскладка не передала или изменила проп корню.

## Где поведение меняется

- `Slider` sdds-insol-next, двойной, `pointerSize="none"` — пересечение `none` срабатывает, видимых
  изменений нет (см. выше).
- `TextField`, `Select`, `Combobox`: корень `TextField` используется и обёрткой чипа
  (`TextFieldChip` получает `rootWrapper={Root}`), теперь обёртка чипа получает те же пересечения, что
  и корень поля, как уже получает его инварианты. В пакетах plasma пересечений у `TextField` нет.
- `TextField` без канала `runtimeProps`, `size: xs` + `labelPlacement: inner`: корню по-прежнему не
  передаётся `labelPlacement`, но пересечение с `labelPlacement: 'inner'` теперь сработает. В пакетах
  plasma таких пересечений нет.

Визуальные тесты затронутых компонентов (`Tabs` и `Slider` sdds-insol-next, `Progress`
sdds-platform-ai) локально не прогонялись: нужна инфраструктура Cypress с эталонными снимками.
