# Отчёт: срез 7 (минимальный), стенд и воспроизведение

Бриф: [slice-7-stand-and-replay.md](../slices/slice-7-stand-and-replay.md). Решение: [0004](../../docs/decisions/0004-stand-verification.md).
Срез сделан урезанно, в лимите 20 минут: инструмент сравнения, стартовые файлы стенда, процедуры и workflow (отдельный PR).

## Что сделано

| Задача | Что | Где |
|---|---|---|
| T7.3 | Команда `replay-diff --record DIR --replay DIR --normalize FILE --out-dir DIR`: таблицы `db/<table>.csv` по ключу первого столбца, ответы `responses.jsonl` попарно как JSON; `diff.json`, `diff.md`; PASS/FAIL/INVALID; код выхода 0/1/2 | `src/main/java/.../ReplayDiff.java`, `Main.java` |
| T7.3 | 8 тестов на учебных снимках, ожидания вручную: совпадение (в т. ч. другой порядок строк), изменённая ячейка (таблица/ключ/столбец), игнорируемый столбец, недостающая и лишняя строка, нет таблицы, ответы, нет папки → INVALID, нормализация без причины → INVALID | `src/test/java/.../ReplayDiffTest.java` |
| T7.2 | Стартовый список нормализации с причиной на каждую строку | `stand/normalize.yaml` |
| T7.5 (частично) | Таблицы снимка: 38 таблиц границы loanaccount + `acc_gl_journal_entry` (39 строк) | `stand/tables-loanaccount.txt` |
| T7.1 | Workflow `cutter-stand.yml` — отдельный PR | PR «cutter: workflow стенда…» |
| T7.6 | Процедуры | `docs/procedures/verify-extraction.md`, `docs/procedures/contract-tests.md` (Spring Cloud Contract) |

## Чем проверено

`./gradlew -p monolith-cutter build --no-daemon --max-workers=1` — см. SHA в PR. Стенд не запускался.

## Что не сделано и не проверено

- Шесть статусов брифа не введены: только PASS/FAIL/INVALID.
- A/A и засеянная поломка (T7.2, T7.4) не прогнаны; `stand/seeded/` нет. Список нормализации — по памяти о схеме, имена столбцов не сверены с Liquibase.
- Запись ответов прокси (п. 3 брифа) нет: `responses.jsonl` сравнивается, если появится, без нормализации полей ответов.
- Команды `scenarios --piece P` нет; сценарии по умолчанию в workflow — пять самых коротких `Loan*.feature` по числу строк, время не измерено (T7.0).
- CSV-разбор не отличает NULL от пустой строки (оба пустые).
- Таблицы с одинаковым первым столбцом в нескольких строках сравниваются как мультимножество строк, без указания столбца.

## Вопросы

- Ключ строки — первый столбец (`order by 1`). Для таблиц без `id` первым столбцом нужен явный ключ в `tables-loanaccount.txt`?
