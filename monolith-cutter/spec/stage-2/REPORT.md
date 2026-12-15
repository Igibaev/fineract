# Ступень 2 — отчёт

Ступень не закрыта: идёт срез 2 (тонкий сквозной путь), затем срез 4.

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
- Чужие чтения (`sql_read` извне) и чужая диспетчеризация команд в рейтинг не входят — бриф их не перечисляет; в отчёте границы они видны.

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
