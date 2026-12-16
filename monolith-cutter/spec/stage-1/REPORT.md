# Ступень 1 — отчёт

Ступень не закрыта: срез 2 прошёл её тонко на одном куске (см. [../stage-2/REPORT.md](../stage-2/REPORT.md)),
срез 3 делает полное измерение несколькими PR. Задачи — [TASKS.md](TASKS.md).

## PR 3a. Таблицы без сущности и деление на куски (T3.1, T3.2)

Проверяемый коммит: `9722bcae5f` (слит в `develop` как `6254f2e21`, PR 14); база `8bde99508ae696e2fda20a502cb4f48ae4aca7c0`. Проверка монолита «Verify Liquibase Changelog Registration» на первом коммите упала: файл учебного монолита `parts/0001_loan.xml` попал под её шаблон частей changelog; переименован в `parts/loan.xml`.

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

## PR 3b. Расширения карты всего монолита (T3.3)

Проверяемый коммит: см. описание PR 3b; база `6254f2e216d470fb0bdea6dd4bc0b073dd11de1f` (`develop`).

### Что сделано

Только в карте всего монолита (`MapBuilder.buildWhole`, команда `map-whole`); карта одного куска (`stage0`, `slice2`) не менялась.

| Расширение | Как распознаётся | В карте |
|---|---|---|
| Фоновые задачи | класс реализует `Tasklet`, `ItemProcessor`, `ItemReader`/`ItemStreamReader`, `ItemWriter`/`ItemStreamWriter`; метод с `@Scheduled`; значения перечисления из `jobs.name_enum` и ссылки `JobName.X` | атрибут класса `background_job`; узлы `job_name:X`; связь `uses_job_name` (code) |
| Клиенты внешних сервисов | импорт `RestTemplate`, `RestClient`, `WebClient`, Feign, `retrofit2`, Kafka, JMS | узел `external_client:<технология>:<класс>`, связь `uses_external` (code). Адрес из конфигурации не читается — в `not_built` |
| Новый конвейер команд | `extends Command<Req>` / `HookableCommand<Req>`; `implements CommandHandler<Req, Res>` (связь по типу запроса); вызов `dispatch(...)` с `new XCommand()` или переменной, созданной так в том же методе | узел `typed_command:<класс>`, `handled_by` и `dispatches_command` (code) |
| Reflection | `Class.forName(...)`, `getBean(...)` не с `X.class` | связь `dynamic_lookup` (suspected) к классу, если литерал его называет, иначе к узлу `dynamic:class:…`/`dynamic:bean:…` (`?` — значение не вычислено) |
| История git | `git log` окна `history.window_days` до даты коммита карты; полный клон обязателен | у класса `commits`, `authors`; связь `changes_with` (origin `history`) при совместных изменениях ≥ `changes_with_min`; коммиты больше `max_files_per_commit` файлов в пары не идут |
| Дубли кода | PMD CPD 7.30.0 (зависимость сборки), порог `duplicates.min_tokens` | связь `duplicates` (code) между классами, `tokens` |
| Скрытые пакеты | `hidden_packages` из `cutter.yaml` | `model_visible: false` у классов пакета |

Граф вызовов методов (необязательная задача брифа) не делался: остальные расширения важнее для рейтинга; уровень классов остаётся, пункт `method_calls` в `not_built`.

### Что проверено и как

| Проверка | Команда / тест | Статус |
|---|---|---|
| Каждое расширение на учебном монолите, ожидания руками | `MapExtensionsTest`: задачи, клиенты, конвейер, reflection, дубли, скрытые пакеты; `HistoryTest`: коммиты, авторы, `changes_with`, неполный клон | PASS |
| Засеянные дефекты (убрали признак — факт исчез) | `implements Tasklet`; импорт `RestTemplate` подменён на класс монолита; `implements CommandHandler`; `getBean("…")`; цикл в одном из дублей переписан; порог больших коммитов поднят — появились 15 лишних пар | PASS |
| Найденный тестом дефект | одна переменная `command` разного типа в разных методах — брался последний тип; помощник `dispatch(new X(), request)` с двумя аргументами не распознавался. На монолите связей диспетчеризации было 35, стало 99; без диспетчера осталось 2 из 90 команд | исправлено |
| Карта всего монолита на `6254f2e21` | `map-whole --history`: 22 с; два запуска — одинаковые байты (14,4 МБ) | PASS |
| Карта куска не изменилась | `./gradlew -p monolith-cutter build slice2`: `stage0` 50 из 50, `slice2` PASS | PASS |

Что нашлось на монолите (`6254f2e21`): классов 5864 в 194 кусках; фоновых задач 57 (`tasklet` 48, `item_reader` 4, `item_writer` 4, `item_processor` 1), имён задач 42; клиентов внешних сервисов 27 (JMS 11, Kafka 7, Retrofit 5, `RestTemplate` 4); команд нового конвейера 90, обработано 89, диспетчеризаций 99; `dynamic_lookup` 60, из них 10 с неизвестной целью; `changes_with` 173; `duplicates` 251. Независимая сверка: `grep 'implements (Tasklet|Item…)'` по `src/main` — 58 файлов; разница в один — `AcmeNoopJobTasklet` из исключённого модуля `custom/acme/loan/job`, остальные 57 совпали по путям.

### Ограничения

- Признаки клиентов внешних сервисов — импорты: класс конфигурации Kafka или JMS тоже считается клиентом.
- Задачи Spring Batch распознаются по простому имени интерфейса; вложенные классы-задачи не видны (атрибут ставится главному типу файла).
