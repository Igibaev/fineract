# Ступень 1 — отчёт

Ступень не закрыта: срез 2 прошёл её тонко на одном куске (см. [../stage-2/REPORT.md](../stage-2/REPORT.md)),
срез 3 делает полное измерение несколькими PR. Задачи — [TASKS.md](TASKS.md).

## PR 3a. Таблицы без сущности и деление на куски (T3.1, T3.2)

Проверяемый коммит: см. описание PR 3a; база `8bde99508ae696e2fda20a502cb4f48ae4aca7c0` (`develop`).

### Что сделано

- **T3.1а. Таблицы без JPA-сущности.** Владелец таблицы выбирается правилами по порядку: 1) кусок класса с `@Table`;
  2) кусок, которому целиком принадлежит модуль, где лежит `createTable`; 3) единственный кусок, чей код пишет в таблицу
  SQL-строкой. Правило записано в узле таблицы (`owner_rule`). Раньше в карту попадали только таблицы с `@Table`.
- **T3.1б. Сверка по полному имени.** Если эталон даёт полное имя класса (с точкой), сверка сравнивает полное имя, иначе — простое.
- **T3.2. Куски.** `cutter.yaml`: корневой пакет `org.apache.fineract`, глубина 2 (ключ фичи как в
  `AllModulesCrossFeatureBoundaryTest`), исключённые модули, `hidden_packages: []`, каталог границ. Утверждённая граница
  важнее деления по глубине; черновик не учитывается. `MapBuilder.buildWhole` строит карту всего монолита: у класса,
  REST-входа, команды и таблицы — атрибут `piece`.
- Черновик границы `loanaccount.yaml` дополнен таблицей `m_loan_arrears_aging` (так и предполагал отчёт ступени 2).

### Что проверено и как

| Проверка | Команда / тест | Статус |
|---|---|---|
| T3.1 на учебном монолите | `WholeMapTest.pieceTablesIncludeTablesWithoutEntity`: три таблицы куска по трём правилам; `foreignStringWriteIntoTableWithoutEntityIsVisible`: `JournalWriter` → `m_demo_loan_tag` (suspected) | PASS |
| T3.1 на монолите | `./gradlew -p monolith-cutter slice2`: таблиц куска 38 (было 37), новая — `m_loan_arrears_aging`, правило `sole_writer` (пишут только `LoanArrearsAgingServiceImpl` и `LoanArrearsAgeingUpdateHandler`; `UpdateNpaTasklet` и `AccountDetailsReadPlatformServiceJpaRepositoryImpl` только читают) | PASS |
| Первый эталон после T3.1 | `stage0`: 50 из 50 FOUND | PASS |
| T3.1б | `GoldenComparisonTest`: D-013 (полное имя) FOUND, D-014 (то же простое имя, другой пакет) MISSING | PASS |
| T3.2 | `WholeMapTest.everyClassIsInExactlyOnePiece`: 14 классов, у каждого один кусок, ожидание выписано руками; `otherNodesGetPieceOfTheirOwner`; `realConfigParsesAndSplitsLikeFeatureKey` | PASS |
| Засеянные дефекты | без правила `sole_writer` — красный `WholeMapTest`; без правила `changelog_module` — красный; без приоритета утверждённой границы — красный; сверка по простому имени — красный `GoldenComparisonTest`; удалён changelog модуля loan — таблица пропала (`seededDefectWithoutChangelogTableIsNotOfPiece`) | PASS |

### Ограничения

- В карте одного куска деление остального монолита неизвестно, поэтому для правила 2 модуль снаружи считается
  принадлежащим одному куску, только если все его классы в одном пакете. В карте всего монолита правило 2 работает по кускам `cutter.yaml`.
- На Fineract правило 2 почти не срабатывает: в крупных модулях (`fineract-provider`, `fineract-core`, `fineract-loan`)
  классы десятков кусков. Таблицы, созданные там без сущности и с несколькими писателями, остаются без владельца.
- `truncate table` не распознаётся как запись (бриф этого не требует; на `m_loan_arrears_aging` не повлияло — там есть `DELETE` и `INSERT`).
