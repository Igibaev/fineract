# Срез 6. Связность куска «до и после» — отчёт

Бриф: [slice-6-coupling-before-after.md](../slices/slice-6-coupling-before-after.md). База ветки: `develop` на
`83bcd7bc3193652f895e5d4151b6e9ac7f16afb2`. Сделан минимальный вариант T6.1–T6.3; T6.4 (публикация workflow) — нет.

## Что сделано

- Команда `coupling --piece P (--before MAP --after MAP | --what-if --map MAP) --config cutter.yaml --out-dir DIR [--boundary FILE]`
  (`Coupling.java`), вид `CouplingView.java`; в `Main.java` — одна строка `case` и строка в usage.
- Связи — только те, что судит правило границ (`BoundaryDiff.ruled`: `depends_on`, `injects`, `accesses_table` с `access: write`,
  `maps_table`, `sql_write`, `sql_read`, `dispatches_command`, `handled_by`, `dynamic_lookup`), через границу из файла границы
  (`Boundary.crosses`). Одна связь на концы и вид, как в `BoundaryDiff`.
- Файл границы: `--boundary` или файл из `boundaries_dir` с тем же `piece`; нет файла — граница только по пакету.
  Новое поле `interface_packages` читается в `Coupling` (запись `Boundary` не менялась); имена относительно куска или полные;
  по умолчанию `<кусок>.api`. REST-точки куска тоже считаются интерфейсом.
- «Что если»: «после» = связи наружу как есть + связи внутрь только в интерфейс; «что разорвать» = остальные связи внутрь.
  «До/после»: «что разорвать» = связи внутрь не в интерфейс, оставшиеся во второй карте.
- `coupling.json`: для каждого состояния — связи, внутрь, наружу, соседи, чужие записи в таблицы куска, таблицы куска, которые
  читает чужой код, команды через границу, по видам и по соседям (in/out); `disappeared`, `appeared`, `to_break` (все строки).
- `coupling.md`: три строки сверху, одна фраза («Было N связей с M соседями, стало K. Осталось разорвать: …»), две схемы Mermaid
  (кусок + до 10 соседей + узел «прочие», не больше 12 узлов; стрелки по направлению с числом, толщина по числу; пунктир на «до» —
  стрелка исчезает; красная на «после» — новая), общие куски строкой под схемами, таблица было/стало/разница с полосками, «что
  разорвать» до 30 строк.
- Общие куски: от них зависят (`depends_on`) не меньше половины кусков карты и не меньше 3 — правило `pieces.md`, но по всем
  кускам карты, а не по первым кандидатам рейтинга.

## Проверки

| Проверка | Статус |
|---|---|
| `./gradlew -p monolith-cutter build installDist --no-daemon --max-workers=1` (Java 21, -Werror), 129 тестов | PASS |
| `CouplingTest.beforeAfterCountsByHand` — до/после на карте из 9 связей, ожидания выписаны руками | PASS |
| `CouplingTest.whatIfKeepsLinksIntoInterface` — связи в `interface_packages` не попадают в «разорвать» | PASS |
| `CouplingTest.interfacePackagesFromBoundaryFile` — поле `interface_packages` и значение по умолчанию | PASS |
| `CouplingTest.markdownNumbersEqualJson` — числа таблицы и фразы в md равны JSON | PASS |
| `CouplingTest.vanishedArrowDashedNewArrowRed` — пунктир/красный | PASS |
| `CouplingTest.atMostTwelveNodesAndSharedNotDrawn` — 15 соседей: ≤ 12 узлов, общий кусок не нарисован | PASS |
| Засеянный дефект: `Coupling.links` пропускает `injects` → 4 из 6 тестов `CouplingTest` красные; дефект убран | PASS (красный, как ожидалось) |
| Mermaid рендерится `mermaid-cli` | NOT RUN |
| `docs/procedures/verify-stage.md` целиком | NOT RUN |
| T6.4: публикация `coupling-<кусок>.md` в `cutter-maps` | NOT RUN (не делалось, отдельный PR) |

## Fineract, займы, «что если»

Карта всего монолита — `map.json.gz` из ветки `cutter-maps` (коммит карты `83bcd7bc`), граница
`docs/decisions/boundaries/loanaccount.yaml` (draft), интерфейс по умолчанию `org.apache.fineract.portfolio.loanaccount.api`.
Команда: `coupling --what-if --map map.json --piece portfolio.loanaccount --config cutter.yaml --out-dir out` (меньше 1 с).

| Метрика | Было | Стало |
|---|---|---|
| Связей через границу | 4912 | 4128 |
| Внутрь куска | 822 | 38 |
| Наружу из куска | 4090 | 4090 |
| Соседей | 86 | 85 |
| Чужие записи в таблицы куска | 3 | 0 |
| Таблицы куска, которые читает чужой код | 10 | 0 |
| Команды через границу | 866 | 854 |

Разорвать: 784 связи внутрь; больше всего — `infrastructure.event` (164), `portfolio.loanproduct` (105),
`portfolio.workingcapitalloan` (72). Общие куски (под схемой): `infrastructure.core`, `infrastructure.security`.
Файл: `/mnt/project-files/cutter-demo/coupling-loanaccount.md`.

## Что не проверено и вопросы

- Mermaid не проверен рендером (`mermaid-cli` не запускался); на GitHub не смотрели.
- Отделимость «как в рейтинге» в `coupling.json` не считается.
- В «что если» связи наружу не трогаются: 854 `handled_by` наружу (команды сущностей куска из `command_entities`, обработчик
  которых вне пакета куска, например `command:LOAN:BUYBACK` → `investor.service`) остаются и в «после». Причину такого числа не
  разбирал. Нужно ли их разрывать — вопрос владельцу.
- У таблиц и команд вне куска владельца карта не знает: они собраны в соседей `(таблицы)`, `(команды)`.
- Режим до/после на двух настоящих картах Fineract не запускался.
