# Синхронизация с доской

Вход: ветка `develop`, файл [../../config/board.yaml](../../config/board.yaml), секрет репозитория
`CUTTER_PROJECT_TOKEN` (classic-токен только с правом `project`). Issues пишутся встроенным `GITHUB_TOKEN` workflow.

Запуск — только workflow `Cutter board` (`.github/workflows/cutter-board.yml`), вручную: кнопкой Run workflow или
запросом `POST /repos/Igibaev/fineract/actions/workflows/cutter-board.yml/dispatches` (из облачной сессии работает).

1. Запустить с `mode: dry-run` (по умолчанию). Workflow строит карту, рейтинг и отчёт о границе (`gradlew slice2`),
   затем выполняет `board setup --dry-run` и `board sync --dry-run`: читает доску и issues, печатает план записей
   строками `PLAN ...`, ничего не пишет.
2. Прочитать план в логе шага «Board plan» и журнал в артефакте `cutter-board-<run_id>` (`journal.jsonl`,
   `decision: dry-run`, `result: not executed`).
3. Если план тот, что ожидался, запустить ещё раз с `mode: apply`. Первый `apply` выполнил владелец 16.12.2026;
   повторные запуски делает плановый тред, каждый раз сначала `dry-run`.
4. После `apply` workflow сам запускает `setup` и `sync` ещё раз в `dry-run` (шаг «Repeat check after apply») и печатает
   строку «повтор: N записей». N > 0 — шаг красный: доска или карточка не находятся повторно (например, фильтр issue
   по автору не сработал и каждый `apply` создавал бы новую issue). Тогда больше не нажимать `apply`, записать вывод в
   REPORT ступени.

Результат: поля проекта из таблицы «Поля проекта» ТЗ; issue «Сервис-кандидат: loanaccount» с рейтингом и ссылкой
на файл границы; карточка в проекте: Статус = Предложено, Шаг пути = 1, Исполнитель = Человек, Сервис = loanaccount;
журнал JSONL в артефакте.

Стоп:

- `FAIL ... 401` или `403/404` — токен не задан, истёк или без права `project`. Токен не печатается; заменить секрет.
- `FAIL project field '...' exists with type ...` — на доске есть поле с тем же именем и другим типом. `setup` чужие поля
  не меняет: переименовать или удалить поле на доске руками.
- `WARN ... lacks options` — у поля на доске нет нужных вариантов. `sync` упадёт на этом поле; добавить варианты руками.
- Ошибка GraphQL на `createProjectV2Field` или `updateProjectV2ItemFieldValue` — схема API разошлась с кодом;
  записать текст ошибки в REPORT ступени и не повторять `apply`.
