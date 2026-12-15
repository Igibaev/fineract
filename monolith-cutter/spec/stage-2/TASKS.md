# Ступень 2 — задачи

Статусы: готово, в работе, не начато. Критерии — в брифе [../slices/slice-2-thin-end-to-end.md](../slices/slice-2-thin-end-to-end.md).

## Срез 2. Тонкий сквозной путь (ступени 0→2)

| № | Задача | Статус |
|---|---|---|
| T2.0 | Проверка API GitHub по документации | готово, в REPORT |
| T2.1 | Команда `rate` | готово |
| T2.2 | Черновик границы `docs/decisions/boundaries/loanaccount.yaml` | готово, `status: draft` |
| T2.3 | Команда `boundary-diff` | готово |
| T2.4 | Команда `board setup` и `board sync` | готово против поддельного сервера (PR 2b); на GitHub — после workflow |
| T2.5 | Workflow `cutter-board.yml`, отдельный PR | не начато: после слияния кода |
| T2.6 | Сквозной запуск: задача Gradle `slice2` и workflow | в работе: `slice2` проходит локально; `dry-run` доски — после T2.5 |
| T2.7 | Отчёт, INTENT ступеней 1 и 2 | в работе: INTENT готовы, REPORT дополняется каждым PR |
