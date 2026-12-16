# Ступень 2 — отчёт

Срез 2 (тонкий сквозной путь) и срез 4 сделаны; итог ступени — раздел «Итог ступени 2» в конце файла, сводный отчёт v1 — [../V1-REPORT.md](../V1-REPORT.md).

## Срез 2. Тонкий срез

Срез делится на три PR по правилу «до 600 строк кода»: 2a — рейтинг и граница (этот раздел), 2b — доска,
2c — workflow `cutter-board.yml` (защищённый путь, отдельно).

### PR 2a. Рейтинг и отчёт о границе

Проверяемый коммит: `f536ea5d9293bd1b859fef6338e00da90df5cf88`, база `35f44fe0cc192211b5dd566d2247c1de83ccbc2e` (`develop`).

#### Что сделано

- `rate --map FILE --repo DIR --out-dir DIR` пишет `rating.json` (формула, значение, входы, пометка источника у каждого числа) и `rating.md`. Сводного балла нет.
- `boundary-diff --base MAP --head MAP --boundary FILE --out FILE.md`: связи через границу, которые есть в `head` и нет в `base`; сравнение по концам, виду и происхождению, без номера строки.
- Черновик границы `docs/decisions/boundaries/loanaccount.yaml`, `status: draft`: пакет, 37 таблиц, 9 сущностей команд — выписаны из карты.
- Задача Gradle `slice2`: карта → рейтинг → отчёт о границе на реальном монолите; падает, если файл границы расходится с картой.
- `spec/stage-1/INTENT.md`, `spec/stage-2/INTENT.md`, `spec/stage-2/TASKS.md`.

#### Что проверено и как

| Проверка | Команда | Статус |
|---|---|---|
| Периметр | `git diff --name-only origin/develop...HEAD \| bash monolith-cutter/scripts/check-scope.sh monolith-cutter/scope/write-allowlist.txt` — 13 путей | PASS |
| Чувствительность проверки периметра | `bash monolith-cutter/scripts/test-check-scope.sh` — строк `WRONG` нет | PASS |
| Эталон | `bash monolith-cutter/scripts/verify-golden.sh monolith-cutter/golden/loanaccount.json .` — `facts: 50, failed: 0` | PASS |
| Сборка, тесты, `stage0` | `./gradlew -p monolith-cutter build` — 28 тестов, карта побайтно повторилась, 50 из 50 фактов | PASS |
| T2.1 на учебном монолите | `RatingTest.threeNumbersOnFixture`: история создаётся тестом, значения посчитаны руками в комментариях | PASS |
| T2.1 неполный клон | `RatingTest.shallowCloneStopsWithClearError` | PASS |
| T2.2 файл разбирается | `BoundaryDiffTest.loanaccountDraftParses`; совпадение с картой — в `slice2` | PASS |
| T2.3 четыре случая брифа | `BoundaryDiffTest`: одинаковые карты, новая связь через границу, связь внутри, связь была в базе (на другой строке) | PASS |
| T2.6 до доски | `./gradlew -p monolith-cutter slice2` на полном клоне | PASS |
| Засеянные дефекты | 1) `crosses` без сравнения сторон — `BoundaryDiffTest` красный; 2) нижняя граница окна убрана из Java-фильтра — тест зелёный: окно уже режет `git log --since`, Java-фильтр дублирует | PASS / находка |
| Независимая сверка частоты изменений | `git log --full-history --no-merges --since=... -- <682 файла>`: 346 коммитов, 71 автор — совпало. Без `--full-history` git даёт 344: упрощение истории прячет 2 коммита | PASS |

#### Рейтинг займов на `35f44fe0cc`

| Число | Значение | Источник |
|---|---|---|
| Нагрузка (заменитель) | 123 REST-входа, 37 таблиц | `load_source: static` |
| Частота изменений | 346 коммитов без слияний за 365 дней до 15.12.2026, 71 автор | `history: upstream-apache` |
| Отделимость | `depends_on` внутрь 729, наружу 2949; чужие записи в таблицы куска 1 (`UpdateNpaTasklet` → `m_loan`); команды куска с обработчиком вне куска 6 (`DELINQUENCY_ACTION:CREATE`, `LOAN:BUYBACK`, `LOAN:CANCEL`, `LOAN:INTERMEDIARYSALE`, `LOAN:SALE`, `LOAN:UPDATEDELINQUENCY`) | карта |

Связи через черновую границу по видам: `depends_on` внутрь 729, наружу 2949; `dispatches_command` внутрь 12;
`handled_by` (команда → обработчик) наружу 6; `sql_read` внутрь 31; `sql_write` внутрь 1.

#### Что не проверено

- Сборка CI (`Cutter build`) идёт на неполном клоне, поэтому `slice2` в `check` не входит; на GitHub он запустится в workflow доски (PR 2c) с `fetch-depth: 0`.
- Частота изменений считает файлы по путям на коммите карты: история до переименования файла не учитывается.
- Чужие чтения (`sql_read` извне) и чужая диспетчеризация команд в рейтинг не входят — бриф их не перечисляет; в отчёте границы они видны. Кандидаты в отделимость для среза 3 (замечание ревью).
- Числа `depends_on` внутрь и наружу не нормированы на размер куска: при сравнении кусков в срезе 3 они будут доминировать над остальными (замечание ревью).
- Файл границы перечисляет 37 таблиц по текущей карте. Когда срез 3 добавит таблицы без JPA-сущности (например, `m_loan_arrears_aging`), `slice2` упадёт на расхождении границы с картой — так и задумано; файл границы обновить вместе с T3.1.

### PR 2b. Команда `board`

Проверяемый коммит: см. описание PR 2b, база `dd7297fe0e969b7b4ce76c32dbd6232101abaff3` (`develop`, после слияния 2a).

#### Что сделано

- `board setup|sync --dry-run|--apply --config FILE [--rating-dir DIR] [--journal FILE]`. Проект — GraphQL с `CUTTER_PROJECT_TOKEN`, issues — REST с `GITHUB_TOKEN`; токены только из окружения.
- `setup`: создаёт недостающие поля из таблицы «Поля проекта» ТЗ (`config/board.yaml`); существующие поля не меняет, при другом типе останавливается.
- `sync`: issue «Сервис-кандидат: loanaccount» с маркером `<!-- cutter:service=loanaccount -->`, рейтингом и ссылкой на файл границы; элемент проекта; Статус = Предложено, Шаг пути = 1, Исполнитель = Человек, Сервис = loanaccount. Пишет только то, что отличается.
- Журнал JSONL: `time, run_id, actor, action, resource, decision, rule, result`, по строке на каждую запись (в dry-run — с `result: not executed`).
- Процедура `docs/procedures/sync-board.md`.
- Карточкой считается только issue автора `issue_author` из конфигурации (`github-actions[bot]`): список запрашивается с `creator=`, автор проверяется ещё раз в коде. Репозиторий публичный, чужая issue с маркером иначе была бы перезаписана (замечание ревью).

#### Ограничения (замечания ревью)

- GitHub отвечает 403 и на вторичный лимит запросов: сообщение называет обе причины, но не различает их.
- В проекте есть встроенное поле Status (Todo/In Progress/Done); наше «Статус» — второе поле рядом. Срез 4: виды группировать по «Статус», встроенное скрыть.
- Тело issue ограничено 65 536 символами. `rating.md` одного куска далеко от предела; при росте рейтинга в срезе 3 обрезать с пометкой.

#### Что проверено и как

| Проверка | Команда | Статус |
|---|---|---|
| `setup` дважды — второй раз ноль записей | `BoardTest.setupTwiceSecondRunWritesNothing` | PASS |
| `sync` дважды — второй раз ноль записей | `BoardTest.syncTwiceSecondRunWritesNothing` | PASS |
| Изменился рейтинг — одна запись (тело issue) | `BoardTest.changedRatingUpdatesOnlyTheIssueBody` | PASS |
| `--dry-run` — ноль записей, план и журнал | `BoardTest.dryRunWritesNothing`: 7 + 6 записей в плане, 0 на сервере | PASS |
| 401 — понятная ошибка без токена | `BoardTest.unauthorizedGivesClearErrorWithoutToken` | PASS |
| Журнал apply без токена | `BoardTest.applyJournalHasEveryWriteWithoutToken` | PASS |
| Чужая issue с маркером не перехватывает карточку | `BoardTest.foreignIssueWithMarkerIsNotTaken`: issue другого автора с маркером не меняется и не попадает в проект; засеянный дефект (без проверки автора) — тест красный | PASS |
| Засеянные дефекты | `sync` всегда пишет поля — красный; dry-run выполняет записи — красный | PASS |
| CLI без токена | `monolith-cutter board sync --dry-run ...` без переменных — `FAIL: read project: environment variable CUTTER_PROJECT_TOKEN is empty` | PASS |
| Запросы к настоящему GitHub | — | NOT RUN: из облачной сессии проект недоступен; первый `dry-run` — в workflow (PR 2c) |

### PR 2c. Workflow `Cutter board`

PR 10, только `.github/workflows/cutter-board.yml` (защищённый путь). Запуск вручную, `mode: dry-run | apply`, по
умолчанию `dry-run`; `apply` только на `develop`; права job `contents: read`, `issues: write`; `CUTTER_PROJECT_TOKEN`
только в шагах board; после `apply` — повторный `dry-run` с порогом «повтор: 0 записей». zizmor 1.33.1 `--offline`:
без находок; `--persona auditor`: `secrets-outside-env` (environment для секрета — настройка владельца).

### T2.6. Сквозной запуск на GitHub (16.12.2026)

Коммит `develop` во всех трёх запусках: `913f9352cbc1fc335a73b7fc7ac622ec6a663c74`.

| Запуск | Кто | Режим | Результат | Статус |
|---|---|---|---|---|
| [49707453990](https://github.com/Igibaev/fineract/actions/runs/49707453990) | владелец | dry-run | `slice2` PASS, рейтинг как выше; план: 7 `create_field` + `create_issue`, `add_item`, 4 `set_field` = 13, совпадает с тестами | PASS |
| [49707759447](https://github.com/Igibaev/fineract/actions/runs/49707759447) | владелец | apply | `writes executed: 7` и `6`; issue [#12](https://github.com/Igibaev/fineract/issues/12) «Сервис-кандидат: loanaccount» создана `github-actions[bot]`; шаг повтора: «повтор: 0 записей» | PASS |
| dry-run после apply (job 153120969958) | плановый тред, через `dispatches` | dry-run | `setup` 0, `sync` 0 записей | PASS |

Подтвердилось на настоящем API: токен читает и пишет проект пользователя; GraphQL-запросы и мутации приняты схемой
(`ProjectV2FieldCommon`, `createProjectV2Field` с `name`, `color`, `description` у вариантов); фильтр
`creator=github-actions[bot]` находит карточку — повторный запуск её не дублирует.

Поправка к прежнему «Actions API закрыт»: из облачной сессии закрыты только части Actions API (секреты, список запусков);
логи job и `workflow_dispatch` (`POST .../dispatches`, ответ 204) работают.

Срез 2 закрыт: пять звеньев (карта, нагрузка, строка рейтинга, отчёт о границе, карточка на доске) прошли одной
кнопкой workflow, запись на доску — после `dry-run`.

### T2.0. Проверка API GitHub по документации (15.12.2026)

| Вопрос | Что подтвердилось | Источник |
|---|---|---|
| Поля и значения проекта | GraphQL: `createProjectV2Field`, `addProjectV2ItemById`, `updateProjectV2ItemFieldValue` (single-select через `singleSelectOptionId`, текст, число). REST тоже есть: `POST /users/{username}/projectsV2/{number}/fields`, items и обновление значений. **Выбран GraphQL**: все три операции описаны в руководстве с примерами для проекта пользователя | [GraphQL projects](https://docs.github.com/en/graphql/reference/projects), [Using the API to manage Projects](https://docs.github.com/en/enterprise-server@3.13/issues/planning-and-tracking-with-projects/automating-your-project/using-the-api-to-manage-projects), [REST fields](https://docs.github.com/en/rest/projects/fields), [REST items](https://docs.github.com/en/rest/projects/items) |
| Дочерние issue | Есть REST: `POST /repos/{owner}/{repo}/issues/{n}/sub_issues` с `sub_issue_id`, право Issues: write. Дочерние наследуют проект родителя | [Sub-issues](https://docs.github.com/en/rest/issues/sub-issues), [changelog 2025-09-11](https://github.blog/changelog/2025-09-11-a-rest-api-for-github-projects-sub-issues-improvements-and-more/) |
| Зависимости (blocked by) | Есть REST: `POST /repos/{owner}/{repo}/issues/{n}/dependencies/blocked_by` с `issue_id`, право Issues: write | [Issue dependencies](https://docs.github.com/en/rest/issues/issue-dependencies) |
| Fine-grained токен и проект пользователя | Нет: REST-эндпоинты проектов пользователя «не работают с fine-grained personal access tokens». Для GraphQL руководство называет classic-токен с `project` или токен GitHub App. **Classic-токен оставить** | [REST fields](https://docs.github.com/en/rest/projects/fields) |
| Виды доски через API | В справочнике GraphQL есть мутация `createProjectV2View`; поля её входа не прочитаны (страница обрезана). Виды — задача среза 4 | [GraphQL projects](https://docs.github.com/en/graphql/reference/projects) |

Не подтверждено документацией: обязательны ли `color` и `description` у варианта поля (`ProjectV2SingleSelectFieldOptionInput`) —
код передаёт все три. Правильность запросов проверит первый реальный запуск.

## Срез 4. Не делать хуже

### PR 4a. Команда `pr-check` (T4.1, T4.3)

Проверяемый коммит: см. описание PR 4a; база `9cca1eff1f639fe305ce381feb42cc42768dcded` (`develop`).

#### Что сделано

- `pr-check --base-repo --head-repo --config --base-sha --head-sha --out-dir [--pr-head --merge-parent] [--repo]`:
  в GitHub не ходит, пишет `comment.md`, `summary.md`, `result.json`; публикует отдельная команда
  `pr-publish --out-dir --repo --pr --pr-head --dry-run|--apply` (в workflow сначала `--dry-run`, затем `--apply`, без
  повторного построения карт; токен есть только у шага публикации). Карты всего монолита базы и кандидата слияния (`MapBuilder.buildWhole`, без истории) строит код системы; исходники
  кандидата — только данные. Границы — все файлы из `boundaries_dir`, черновики тоже (бриф: «работает по черновику и пишет об этом»).
- Правило границ (`BoundaryDiff.newCrossings`) судит только связи-зависимости: `depends_on`, `injects` (code и suspected),
  `accesses_table` только с `access: write` (запись через чужой репозиторий), `maps_table`, `sql_write`, `sql_read`,
  `dispatches_command`, `handled_by`, `dynamic_lookup`. Дубли кода и совместные изменения — не зависимости, не судятся.
  Команды нового конвейера (`typed_command`) граница теперь различает по пакету.
- Новая связь сравнивается по концам и виду, **без происхождения**: когда у интерфейса появляется вторая реализация, старая
  связь `injects` меняет `code` на `suspected` — это не новая связь; новой остаётся только связь к новой реализации.
- Статусы (с поправкой ревью): PASS (новых связей нет, итог `success`, комментарий не пишется, прежний помечается снятым);
  FAIL (комментарий, итог `neutral`); BLOCKED (нет кандидата слияния, конфликт с базой — комментарий прямо говорит «это не
  значит, что новых связей нет», итог `neutral`); INVALID (сбой инструмента: карта не построилась, нет файлов границ; или
  `refs/pull/N/merge` построен не для текущей головы PR — комментарий не трогается, итог **всегда `failure`**, чтобы сломанная
  проверка не выглядела как работающая).
- Имена классов, таблиц, кусков и пути приходят из кода PR: в комментарии они экранируются (код — без обратных кавычек и
  черты таблицы, текст ссылки — с экранированными `[ ] ( ) @ |` и др.), путь в адресе ссылки кодируется, подписи Mermaid
  чистятся. Чужой PR не вставит ссылку, картинку или упоминание.
- **Ворота не блокируют слияние**: `pr_check.blocking: false` в `cutter.yaml`, итог `neutral` (принцип 12 ТЗ, режим ступени 2).
  При `true` FAIL и BLOCKED тоже дают `failure`. Значения нет — ошибка запуска, а не молчаливое умолчание.
  Workflow (следующий PR) читает `cutter.yaml` из базовой ветки, поэтому PR сам себе ворота не переключит; сливает владелец.
- Комментарий (4г'): первая фраза без терминов «Этот PR добавляет N новых связей между кусками X и Y», схема Mermaid
  (куски и стрелка с числом связей), строка о статусе границы, таблица «Что | Откуда | Куда | Где в коде» (ссылка на строку
  в коммите кандидата, не больше 30 строк, остальное — в job summary), ограничения карты — последней строкой.
- Публикация (`PrComment`): один комментарий системы на PR — маркер `<!-- cutter:boundary-check -->` и автор
  `github-actions[bot]`; обновляется, а не плодится; тот же текст — без записи. Итог — check run `Cutter boundaries` на
  голове PR. Каждая запись — строка JSONL (`rule: pr-check/1`); в `--dry-run` только план.

#### Что проверено и как

| Проверка | Команда / тест | Статус |
|---|---|---|
| Внедрение и запись через чужой репозиторий — новые связи | `PrCheckTest.injectionAndForeignRepositoryWriteAreNewCrossings`: засеянный `Refunds` в куске acct — 2 `depends_on`, `injects` code, `accesses_table` write; ожидание выписано руками | PASS |
| Вторая реализация интерфейса | `secondImplementationGivesOnlyTheNewSuspectedInjection`: одна новая связь `injects` suspected к новой реализации | PASS |
| Не судятся дубли, история, объявление репозитория | `historyDuplicatesAndRepositoryDeclarationsAreNotRuleLinks` | PASS |
| Вид комментария | `commentStartsWithPlainSentenceThenDiagramThenTableAndLimitsLast`; падежи — `manyPairsAndRussianPlurals`; обрезка — `longListIsCutWithCount` | PASS |
| T4.3 ворота | `blockingConfigTurnsTheSameResultIntoFailure`; `realConfigIsNotBlockingTestConfigIs`: основная `false`, тестовая (`whole-config`) `true`; `blockedIsNeverSilentAndFailsWhenBlocking`; `invalidIsAlwaysFailureEvenWhenNotBlocking` | PASS |
| Экранирование | `namesFromThePrAreEscaped`: путь `acct/[x](http:/evil) @owner\|.java` и класс с обратной кавычкой — ни ссылки, ни упоминания, ни выхода из ячейки | PASS |
| Один комментарий, обновление, снятие | `PrCommentTest`: первый FAIL — создать; второй коммит — обновить тот же; тот же текст — не писать; PASS после FAIL — «Снято», прежний текст зачёркнут; PASS без комментария — ничего; INVALID — комментарий не тронут, итог `failure`; чужой комментарий с маркером не берётся; dry-run — ноль записей, план и журнал; токена нет в журнале | PASS |
| CLI | `pr-check` с головой PR, не совпавшей с родителем кандидата слияния, — INVALID; `pr-publish --dry-run` — только `PLAN create_check`, комментарий не запрашивается | PASS |
| Засеянные дефекты | ключ с происхождением — красный `secondImplementation…`; без фильтра видов — красный `historyDuplicates…`; без проверки автора — красный `foreignComment…` | PASS |
| На монолите | `pr-check` на `9cca1eff1` против копии с засеянным `SeededLoanCloser` в `accounting.journalentry`: FAIL, 5 новых связей (3 `depends_on`, `injects` → `LoanWritePlatformServiceJpaRepositoryImpl`, запись в `m_loan` через `LoanRepository`), две карты за 45 с | PASS |
| Сборка, тесты, `stage0` | `./gradlew -p monolith-cutter build`: `stage0` 50 из 50 | PASS |
| Периметр, чувствительность, эталон | `check-scope.sh` — 10 путей PASS; `test-check-scope.sh` — без `WRONG`; `verify-golden.sh` — PASS | PASS |

#### Что не проверено

- Запросы к настоящему GitHub (комментарий, check run): NOT RUN — проверит workflow следующего PR на синтетическом PR (T4.1).
- `handled_by` идёт от команды к обработчику: если обработчик чужой команды лежит в куске, связь считается «изнутри наружу»
  по концам, хотя по смыслу это кусок обслуживает чужую команду. Текст «команду обрабатывает класс» это передаёт.

### PR 4b. Модель карточек, застревание и расход как чистая функция (T4.4–T4.7)

Проверяемый коммит: см. описание PR 4b; база — `develop` после PR 25.

#### Что сделано

- `BoardPlan.plan(что должно быть, доска, now, пороги) → действия`. Памяти между запусками нет: текущий шаг, окно карточек,
  блокировки и статусы вычисляются заново. Действия ссылаются на карточки ключами (`loanaccount`, `loanaccount#2`).
- Модель по ТЗ «Доска GitHub»: карточка сервиса — родитель, шаги пути — дочерние issue, шаг N заблокирован шагом N-1
  (blocked by), карточки только на `lookahead: 3` шага от текущего. Текущий шаг — первый не «Готово». Путь (10 шагов,
  целевой исполнитель для ступени 4+) — в `config/board.yaml`. `path.agents_enabled: false`: до ступени 4 шаги делает
  человек с ИИ-помощником (ТЗ «Ограничения по ступеням», ступень 3), поэтому план ставит всем шагам «Человек» (правка ревью).
- Статусы, которые ставят люди и агенты, система не трогает. Два своих перехода: текущий шаг из «Предложено» в
  «Готово к работе» (предыдущий закрыт) и застревание.
- `Stuck`: шесть видов в порядке таблицы ТЗ, пороги в `cutter.yaml` (`stuck`): попытки 3, тишина 30 мин, ожидание человека
  1 рабочий день по календарю `calendar` (Asia/Qyzylorda, пн–пт, 9–18: то же местное время следующего рабочего дня; момент
  вне рабочего времени сдвигается на начало ближайшего рабочего периода), время карточки 24 ч (в ТЗ числа нет — стартовое
  значение исполнителя), лимит токенов не задан, PR 600 строк, проверка периметра по имени check run
  `Write scope of monolith-cutter PRs` (GitHub называет check run по job, а не по workflow «Cutter scope»), человек `Igibaev`. Время — из событий карточки и её PR и времени ответа GitHub.
  Срабатывание: «Застрял», причина из списка, назначение на человека, комментарий: строка «Нужно от @человека: …»,
  затем пять пунктов ТЗ по порядку. На одно срабатывание система реагирует один раз: её комментарий с той же причиной
  не раньше момента срабатывания — карточка не трогается (человек мог вернуть её в работу). Снимает «Застрял» человек
  (статусом) или прошедшая проверка после комментария о застревании; таймером — никогда.
- Расход: «Расход» карточки сервиса = сумма «Расход» её шагов; ни у одного шага нет значения — поле не пишется.

#### Что проверено и как

| Проверка | Тест | Статус |
|---|---|---|
| Пустая доска — сервис и три шага, порядок действий выписан руками (25 действий) | `BoardPlanTest.emptyBoardGetsServiceAndThreeStepCardsInOrder` | PASS |
| T4.4 второй запуск подряд — ноль действий | `secondRunInARowPlansNothing` | PASS |
| T4.4 процесс убит после k записей, для каждого k от 0 до 24 — следующий запуск доводит до того же состояния | `killedMidRunNextRunReachesTheSameState` | PASS |
| Шаг 1 «Готово» — окно сдвигается, создаётся шаг 4, шаг 2 «Готово к работе», у сервиса шаг 2 | `doneStepMovesTheServiceAndOpensTheNextCard` | PASS |
| Статусы людей не перезаписываются | `statusesSetByPeopleAreNotOverwritten` | PASS |
| T4.7 сумма расхода по сервису (1200 + 350,5 = 1550,5; + 49,5 = 1600) | `spendIsSummedPerServiceOnTheServiceCard` | PASS |
| T4.5 шесть видов с ручными временами, по паре «сработал / ещё нет» на каждый | `StuckTest.agentToldItself`, `goesInCircles`, `silentAfterThirtyMinutes`, `outOfTokensOrTime`, `sprawledPr`, `waitsForHumanLongerThanAWorkingDay` | PASS |
| Комментарий: «нужно от человека» первым, затем пять пунктов по порядку | `stuckCommentHasAskFirstThenFivePointsInOrder` | PASS |
| T4.6 «Застрял» без человека и проверки остаётся на запусках через 1 мин … 30 дней; комментарий человека не снимает; прошедшая проверка снимает | `stuckStaysStuckWithoutHumanOrPassingCheckAndUnsticksOnPassingCheck` | PASS |
| Человек вернул в работу — то же молчание не застревает повторно; новое молчание — застревает | `humanReturnedTheCardToWorkTheSameSilenceDoesNotStickItAgain` | PASS |
| Исполнители: без агентов все шаги «Человек», с агентами — целевые из `board.yaml` | `configHasTenStepsLookaheadThreeAndNoAgents`, `withAgentsEnabledStepsGetTheirTargetExecutor` | PASS |
| Рабочий календарь: пятница 17:00 → понедельник 17:00 ещё нет, 17:01 — «Ждёт человека»; вечер 18:30 → ночью нет, через рабочий день от 9:00; до 9:00 — с 9:00 | `waitsForHumanLongerThanAWorkingDay`, `workingDayCalendarSkipsTheWeekendAndTheNight` | PASS |
| Имя проверки периметра из настоящего ответа API (check-runs PR 24: `Write scope of monolith-cutter PRs`), чтение из `cutter.yaml` | `scopeCheckIsReadByTheCheckRunNameFromTheRealConfig` | PASS |
| Засеянные дефекты: без проверки «уже реагировал» — красный `humanReturned…`; порог тишины `>=` вместо `>` — красный `silentAfterThirtyMinutes` | | PASS |

#### Что не проверено

- Чтение доски и запись на GitHub (issues, sub-issues, blocked by, поля, комментарии) — следующий PR 4b-io с поддельным
  HTTP-сервером; реальная доска — после него, через workflow `Cutter board` с dry-run.
- Праздники календарь не знает: только дни недели.

### T4.1. Синтетический PR на GitHub

Демо-PR [#24](https://github.com/Igibaev/fineract/pull/24) «[demo] … — не сливать», не закрывается: нужен для показа в срезе 5.
Первый запуск workflow на `pull_request_target` закончился `startup_failure` (run 49721202242): с 2 декабря 2026 GitHub
по умолчанию блокирует этот триггер в публичных репозиториях. Проверка переделана на `pull_request` + `workflow_run` (PR 25).

| Коммит PR 24 | Что в нём | Запуск «Cutter boundaries» | Итог |
|---|---|---|---|
| `4f88621dc` | засеянный `DemoLoanCloser`: внедрение `LoanWritePlatformService`, запись в `m_loan` и `m_loan_transaction` через чужие репозитории | [49721976297](https://github.com/Igibaev/fineract/actions/runs/49721976297) | комментарий 7759739548 создан, 8 новых связей; check `neutral` / FAIL |
| `450b22254` | убрана вторая засеянная связь | [49722502109](https://github.com/Igibaev/fineract/actions/runs/49722502109) | **тот же** комментарий обновлён: 5 связей; `neutral` |
| `127861709` | класс удалён | [49722731461](https://github.com/Igibaev/fineract/actions/runs/49722731461) | комментарий «**Снято.**», прежний текст зачёркнут; check `success` / PASS |
| `cbc4cfb96` | класс возвращён для демо | — | живой комментарий с нарушением |

PR без кода монолита (PR 26, [49722698989](https://github.com/Igibaev/fineract/actions/runs/49722698989)): check `success`, комментария нет.

### T4.2. Повтор PR Apache

Пять недавних PR `apache/fineract`, которые уже есть в истории `develop` форка как коммиты слияния: база — первый родитель
слияния, кандидат — само слияние (тот же кандидат, что проверил бы workflow). Инструмент с `develop` после PR 26, `cutter.yaml`
и черновая граница займов из `develop`.

| PR | Слияние | Файлов | Итог | Найденные связи | Разбор |
|---|---|---|---|---|---|
| [7304](https://github.com/apache/fineract/pull/7304) journal entries для отложенных сборов | `1d48fe046` | 17 | FAIL, 2 | `LoanJournalEntryPosterImpl` → `PlatformDataIntegrityException` (infrastructure.core); `LoanJournalEntryPosterImpl` → `ChargeAmortizationIncomeType` (portfolio.charge) | обе настоящие новые зависимости в коде; первая — на общую инфраструктуру (исключение платформы), для человека это шум |
| [7227](https://github.com/apache/fineract/pull/7227) chargeback для working capital | `6ff05e1e4` | 42 | FAIL, 1 | `WorkingCapitalLoanCreditAllocationRule` → `LoanTransactionType` (portfolio.loanaccount) | настоящая: кусок оборотных займов начал зависеть от перечисления займов |
| [7278](https://github.com/apache/fineract/pull/7278) запросы реструктуризации на QueryDSL | `b64bb5175` | 2 | PASS | — | изменение внутри куска займов |
| [7299](https://github.com/apache/fineract/pull/7299) FINERACT-3006 | `65eafacd0` | 4 | PASS | — | — |
| [7197](https://github.com/apache/fineract/pull/7197) разделы COB займов на QueryDSL | `fd25aeea7` | 4 | PASS | — | — |

Ложных срабатываний (связи, которой нет в коде) — 0 из 3, порог брифа «больше трети» не достигнут. Одна из трёх — связь с
общей инфраструктурой (`infrastructure.core`): верная, но малополезная. Предложение владельцу (не сделано): список общих
кусков, связи с которыми правило не показывает. Пропуски (связь есть, правило молчит) повтор не проверял.

### PR 4b-io. Чтение и запись доски на GitHub (T4.4, T4.5)

Проверяемый коммит: см. описание PR; база — `develop` после PR 26.

#### Что сделано

- `BoardSync`: читает доску (элементы проекта и поля одним запросом GraphQL с постраничностью; issues автора
  `github-actions[bot]` с маркером сервиса или шага; дочерние, blocked by, комментарии; PR по ссылке в карточке — размер,
  коммиты, check runs головы), считает `BoardPlan.plan` и выполняет: issue, добавление в проект, sub-issue, blocked by,
  поля (выбор, число, текст, очистка), исполнитель, комментарий. Время — заголовок `Date` ответа GitHub.
- `board sync` теперь требует `--cutter-config` (пороги застревания и календарь) и пишет сводку `--summary` для job summary:
  «Карточек создано: N, сдвинуто: M, застряло: K» со ссылками. «Сдвинуто» — смена статуса или шага у карточки, которая
  была до запуска; начальные поля новых карточек не считаются.
- Старый `Board.sync` (одна карточка сервиса) удалён; `Board` оставил только `setup`.
- `GitHub.lastDate()` — время ответа GitHub.

#### Что проверено и как

| Проверка | Тест | Статус |
|---|---|---|
| Первый запуск: сервис, три шага, дочерние, blocked by, поля; 25 действий + 4 добавления в проект = 29 записей; второй запуск — 0 | `BoardSyncTest.firstRunBuildsTheServiceWithThreeStepsSecondRunWritesNothing` | PASS |
| T4.4 по HTTP: сервер отвечает 500 после k записей, для каждого k = 0…28 — следующий запуск доводит до того же состояния, третий — 0 записей | `killedAfterAnyWriteTheNextRunReachesTheSameState` | PASS |
| dry-run: 0 записей, 25 строк журнала `not executed`, сводка с пометкой dry-run | `dryRunWritesNothingButJournalsThePlan` | PASS |
| Чужая issue с маркером не берётся | `foreignIssueWithMarkerIsNotTaken` | PASS |
| T4.5 по HTTP: «В работе, Агент», последнее событие 31 минуту назад по `Date` GitHub → «Застрял», «Молчит», исполнитель, комментарий от бота; повтор — 0 записей | `silentAgentCardGetsStuckOnTheFakeBoardAndStaysStuck` | PASS |
| PR по ссылке в комментарии: 500 + 200 строк при норме 600 → «Расползся» | `prLinkedInTheCardIsReadAndTooBigPrSprawls` | PASS |
| Токенов нет в журнале и выводе | `tokensNeverReachTheJournalOrOutput` | PASS |
| `board setup` (прежние тесты) | `BoardTest` | PASS |

#### Что не проверено

- Мутация `clearProjectV2ItemFieldValue` на настоящем API (первый apply её не вызывал).

#### Настоящая доска (16.12.2026, после PR 28)

| Запуск | Итог |
|---|---|
| dry-run [49725722512](https://github.com/Igibaev/fineract/actions/runs/49725722512) | setup 0; sync 21: тело карточки сервиса (новый коммит карты), 3 шага, 3 дочерних, 2 blocked by, 12 полей |
| apply [49726214645](https://github.com/Igibaev/fineract/actions/runs/49726214645) (запускал планировщик) | 21 запись; повтор 0 + 0. Созданы [#29](https://github.com/Igibaev/fineract/issues/29), [#30](https://github.com/Igibaev/fineract/issues/30), [#31](https://github.com/Igibaev/fineract/issues/31) — шаги 1–3, дочерние у [#12](https://github.com/Igibaev/fineract/issues/12) |

REST sub-issues, dependencies/blocked_by, добавление в проект и поля на новых элементах на настоящем API работают.
Тело карточки сервиса обновляется при каждом движении `develop`: в нём коммит карты (решение планировщика — оставить).
- `HttpServer` JDK сам ставит заголовок `Date` по настоящим часам, поэтому в тестах по HTTP события кладутся в прошлое;
  сдвиг часов GitHub проверен только чистыми тестами `StuckTest`.

### PR 4в. Виды доски (T4.8)

Проверяемый коммит: см. описание PR; база — `develop` после PR 28.

#### Что сделано

- Раздел `views` в `config/board.yaml`: четыре вида ТЗ — «Всё, что стоит», «Моя очередь», «Путь сервиса», «Расход».
  Поля по имени; встроенного Status нет ни в одном виде.
- `board setup` после полей создаёт недостающие виды по имени через REST `POST /users/{id}/projectsV2/{n}/views`
  (версия API `2026-03-10`, [документация](https://docs.github.com/rest/projects/views)); номер пользователя и номера
  полей (`databaseId`) — из того же запроса GraphQL, что и поля. Существующие виды не меняются. Если поля созданы в
  этом же `apply`, проект перечитывается, чтобы взять их номера.
- Отказ API на вид не останавливает `setup`: `WARN` со ссылкой на процедуру, ошибка в журнале, `views not created: N`.
  Повторная проверка после `apply` тогда красная — вид надо сделать руками по
  [../../docs/procedures/board-views.md](../../docs/procedures/board-views.md) с тем же именем.
- `GitHub`: запрос к проекту по REST токеном проекта; в ошибке 4xx/5xx — текст `message` из ответа GitHub.

#### Что проверено и как

| Проверка | Тест | Статус |
|---|---|---|
| Четыре вида ТЗ; все поля видов есть среди полей доски; встроенного Status нет | `BoardTest.configHasFourViewsFromSpec` | PASS |
| Тела запросов: раскладка, фильтр, группа и колонки по номеру поля, видимые поля без Status, сортировка; версия API `2026-03-10` | `viewsAreCreatedByFieldNumbersWithoutBuiltInStatus` | PASS |
| Второй `setup` — 0 записей (поля и виды) | `setupTwiceSecondRunWritesNothing` | PASS |
| Вид с тем же именем есть — не трогается | `existingViewIsLeftAlone` | PASS |
| 422 на вид — `setup` доходит до конца, 4 ошибки в журнале, `WARN` со ссылкой на процедуру | `refusedViewDoesNotStopSetupAndPointsToTheProcedure` | PASS |

#### Что не проверено

- Настоящий API: доступ classic-токена `project` к `POST /users/{id}/projectsV2/{n}/views` (документация не называет
  scope для проектов пользователя), синтаксис фильтра для поля с кириллическим именем (`статус:Застрял`), группировка по
  полю-выбору. Проверит первый `apply` после слияния; итог — сюда.
- Возраст застревания и сумма «Расход» по группам API не задаёт — это ручные шаги в процедуре.

### PR 4в-2. Путь вида по логину (T4.8)

Первый `apply` после PR 32 ([49727488693](https://github.com/Igibaev/fineract/actions/runs/49727488693)): все четыре
`create_view` — 404 на `/users/{номер}/projectsV2/6/views`; карточки и поля записались, повтор — 4, job красный.

Причина [Likely]: документация называет параметр `user_id` («The unique identifier of the user»), но клиент самого GitHub
(`github/gh-aw`, `actions/setup/js/update_project.cjs`) передаёт туда логин владельца (`user_id: projectInfo.ownerLogin`),
по коду найдено поиском GitHub. Проверка: следующий `apply`.

- Путь: сначала `/users/Igibaev/...`, на 404 — `/users/{номер}/...`; путь пишется в текст ошибки.
- Виды не входят в число записей `setup`: отдельная строка `views planned|created: N`. Если оба пути отказали —
  `WARN`, `::warning::` в сводке, вид руками по процедуре, повторная проверка зелёная (решение планировщика).

| Проверка | Тест | Статус |
|---|---|---|
| Путь по логину | `BoardTest.viewPathUsesTheLoginLikeGitHubsOwnClient` | PASS |
| 404 по логину — повтор по номеру | `loginRefusedWith404TheUserNumberIsTried` | PASS |
| Оба пути 404 — предупреждение, повтор setup: записей 0, видов 4 | `bothPathsRefusedTheViewIsAWarningNotAWriteSoTheRepeatCheckStaysGreen` | PASS |
| 422 не повторяется по номеру | `refusedViewDoesNotStopSetupAndPointsToTheProcedure` | PASS |
# Итог ступени 2

Ступень 2 «Не делать хуже» по критериям ТЗ (с поправкой И6: команды у форка нет, PR команды заменены синтетическими и
повторёнными). Принимает владелец словом «дальше».

## 1. Что сделано

| PR | Что | Задачи |
|---|---|---|
| [22](https://github.com/Igibaev/fineract/pull/22) | `pr-check`, `pr-publish`: новые связи через границу, один комментарий на PR, check run | T4.1, T4.3 |
| [25](https://github.com/Igibaev/fineract/pull/25) (вместо [23](https://github.com/Igibaev/fineract/pull/23)) | workflows `pull_request` + `workflow_run` | T4.1 |
| [24](https://github.com/Igibaev/fineract/pull/24) | синтетический демо-PR, не сливается | T4.1 |
| [26](https://github.com/Igibaev/fineract/pull/26) | `BoardPlan`, `Stuck`, рабочий календарь | T4.4–T4.7 |
| [27](https://github.com/Igibaev/fineract/pull/27) | `BoardSync`: чтение и запись доски | T4.4, T4.5 |
| [28](https://github.com/Igibaev/fineract/pull/28) | `Cutter board` по расписанию с флагом, план в job summary | T4.4 |
| [32](https://github.com/Igibaev/fineract/pull/32), [33](https://github.com/Igibaev/fineract/pull/33) | виды доски; путь вида по логину | T4.8 |

## 2. Критерии ТЗ

| Критерий | Состояние |
|---|---|
| PR с новым нарушением границы получает понятный комментарий | выполнен на PR 24 и повторе пяти PR Apache [Certain] |
| Карточки создаются и двигаются без ручных действий | создаются — apply 49726214645 [Certain]; сдвиг окна при «Готово» — тестом `doneStepMovesTheServiceAndOpensTheNextCard`, на настоящей доске шаг ещё никто не закрыл |
| Искусственно зависший агент попадает в «Застрял» с причиной в пределах порога | тестами всех шести видов [Certain]; на настоящей доске — T4.5 ниже |
| Перезапуск не теряет состояние | состояние только на GitHub; убийство после каждой записи k = 0…28 — следующий запуск доводит до того же [Certain, тест по HTTP]; на настоящей доске повтор после apply — 0 записей [Certain] |

## 3. Что не проверено и почему

- Блокирующая проверка на GitHub не включалась: в основной конфигурации `blocking: false` по брифу; `failure` при
  `blocking: true` проверен тестом.
- Агентов нет, поэтому четыре вида застревания из шести видны только в тестах.
- Пропуски правила границ (связь есть, правило молчит) повтором PR Apache не измерялись.
- Праздники рабочий календарь не знает.

## 4. Где результат расходится с ТЗ

- `pull_request_target` не используется: GitHub блокирует его в публичных репозиториях с 02.12.2026.
- Все шаги пути — «Человек» до ступени 4 (`agents_enabled: false`).
- В видах доски нет возраста застревания и суммы по группам: API их не задаёт, ручные шаги — в
  `docs/procedures/board-views.md`.

## 5–7. Допущения, вопросы, следующая ступень

В сводном отчёте [../V1-REPORT.md](../V1-REPORT.md).
