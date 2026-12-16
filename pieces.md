# Куски и связи между ними

> **Что это:** первые 10 кандидатов (жирная рамка) и их ближайшие соседи по коду. Подпись линии — сколько связей `depends_on` между кандидатом и соседом в обе стороны. Общие куски, от которых зависят почти все, вынесены в таблицу под схемой. Не больше 25 узлов.
>
> **Коммит монолита:** `fdd94f1df24b9d2f4b058f7d079c0fb9f1394bcf`
>
> **Не учтено:** реальная нагрузка (метрик нет — «нагрузка» здесь число REST-входов, таблиц и фоновых задач), граф вызовов методов, связи через reflection и интерфейсы с реализацией в другом куске (см. `not_built` в карте).

```mermaid
graph LR
    n0["#1 portfolio.loanaccount<br/>балл 0.83"]
    n1["#2 portfolio.savings<br/>балл 0.57"]
    n2["#3 portfolio.workingcapitalloan<br/>балл 0.54"]
    n3["#4 cob<br/>балл 0.32"]
    n4["#5 portfolio.client<br/>балл 0.31"]
    n5["#6 spm<br/>балл 0.26"]
    n6["#7 template<br/>балл 0.25"]
    n7["#8 infrastructure.campaigns<br/>балл 0.24"]
    n8["#9 investor<br/>балл 0.24"]
    n9["#10 infrastructure.hooks<br/>балл 0.24"]
    n10["portfolio.loanproduct"]
    n11["portfolio.charge"]
    n12["portfolio.calendar"]
    n13["portfolio.interestratechart"]
    n14["infrastructure.bulkimport"]
    n15["portfolio.workingcapitalloanproduct"]
    n16["portfolio.delinquency"]
    n17["infrastructure.codes"]
    n18["command.core"]
    n19["infrastructure.sms"]
    n20["infrastructure.reportmailingjob"]
    n21["accounting.financialactivityaccount"]
    n0 -- "360" --- n10
    n0 -- "96" --- n11
    n0 -- "94" --- n12
    n1 -- "69" --- n11
    n1 -- "57" --- n13
    n1 -- "55" --- n14
    n2 -- "92" --- n15
    n2 -- "70" --- n0
    n2 -- "44" --- n16
    n3 -- "60" --- n0
    n3 -- "35" --- n1
    n3 -- "32" --- n2
    n4 -- "47" --- n1
    n4 -- "39" --- n0
    n4 -- "35" --- n17
    n5 -- "6" --- n4
    n6 -- "10" --- n18
    n6 -- "10" --- n9
    n6 -- "3" --- n7
    n7 -- "28" --- n19
    n7 -- "18" --- n20
    n7 -- "15" --- n4
    n8 -- "44" --- n0
    n8 -- "5" --- n10
    n8 -- "4" --- n21
    n9 -- "17" --- n18
    n9 -- "4" --- n4
    n9 -- "3" --- n19
    classDef top stroke-width:3px
    class n0 top
    class n1 top
    class n2 top
    class n3 top
    class n4 top
    class n5 top
    class n6 top
    class n7 top
    class n8 top
    class n9 top
```

## Общие куски

От этих кусков зависят 5 или больше первых кандидатов. Число — связи `depends_on`.

| Общий кусок | Кандидаты и связи |
|---|---|
| `infrastructure.core` | `portfolio.loanaccount` 1024, `portfolio.savings` 741, `portfolio.workingcapitalloan` 365, `cob` 159, `portfolio.client` 243, `spm` 20, `template` 13, `infrastructure.campaigns` 180, `investor` 126, `infrastructure.hooks` 30 |
| `infrastructure.security` | `portfolio.loanaccount` 30, `portfolio.savings` 53, `portfolio.workingcapitalloan` 14, `cob` 4, `portfolio.client` 24, `spm` 8, `template` 1, `infrastructure.campaigns` 8, `investor` 2, `infrastructure.hooks` 1 |
| `commands` | `portfolio.loanaccount` 178, `portfolio.savings` 215, `portfolio.workingcapitalloan` 88, `cob` 9, `portfolio.client` 52, `infrastructure.campaigns` 44, `investor` 26, `infrastructure.hooks` 2 |
| `useradministration` | `portfolio.loanaccount` 12, `portfolio.savings` 20, `portfolio.workingcapitalloan` 7, `cob` 4, `portfolio.client` 7, `spm` 3, `infrastructure.campaigns` 4, `infrastructure.hooks` 3 |
| `infrastructure.configuration` | `portfolio.loanaccount` 45, `portfolio.savings` 19, `portfolio.workingcapitalloan` 3, `cob` 3, `portfolio.client` 6, `infrastructure.campaigns` 5, `investor` 3 |
| `infrastructure.event` | `portfolio.loanaccount` 418, `portfolio.savings` 46, `portfolio.workingcapitalloan` 151, `cob` 35, `portfolio.client` 23, `infrastructure.campaigns` 16, `investor` 16 |
| `batch` | `portfolio.loanaccount` 40, `portfolio.savings` 8, `portfolio.workingcapitalloan` 38, `portfolio.client` 3, `investor` 1, `infrastructure.hooks` 1 |
| `organisation.office` | `portfolio.loanaccount` 16, `portfolio.savings` 4, `portfolio.workingcapitalloan` 1, `portfolio.client` 9, `infrastructure.campaigns` 3, `investor` 2 |
| `accounting.journalentry` | `portfolio.loanaccount` 14, `portfolio.savings` 9, `portfolio.workingcapitalloan` 4, `portfolio.client` 2, `investor` 22 |
| `infrastructure.dataqueries` | `portfolio.loanaccount` 19, `portfolio.savings` 26, `portfolio.workingcapitalloan` 4, `portfolio.client` 17, `infrastructure.campaigns` 22 |
| `infrastructure.jobs` | `portfolio.loanaccount` 31, `portfolio.savings` 17, `portfolio.workingcapitalloan` 3, `cob` 61, `infrastructure.campaigns` 7 |
| `organisation.monetary` | `portfolio.loanaccount` 238, `portfolio.savings` 104, `portfolio.workingcapitalloan` 45, `portfolio.client` 17, `investor` 3 |
| `portfolio.account` | `portfolio.loanaccount` 106, `portfolio.savings` 81, `portfolio.workingcapitalloan` 2, `cob` 2, `portfolio.client` 18 |

## Схема списком

- `portfolio.loanaccount` — `portfolio.loanproduct`: 360 связей
- `portfolio.loanaccount` — `portfolio.charge`: 96 связей
- `portfolio.loanaccount` — `portfolio.calendar`: 94 связей
- `portfolio.savings` — `portfolio.charge`: 69 связей
- `portfolio.savings` — `portfolio.interestratechart`: 57 связей
- `portfolio.savings` — `infrastructure.bulkimport`: 55 связей
- `portfolio.workingcapitalloan` — `portfolio.workingcapitalloanproduct`: 92 связей
- `portfolio.workingcapitalloan` — `portfolio.loanaccount`: 70 связей
- `portfolio.workingcapitalloan` — `portfolio.delinquency`: 44 связей
- `cob` — `portfolio.loanaccount`: 60 связей
- `cob` — `portfolio.savings`: 35 связей
- `cob` — `portfolio.workingcapitalloan`: 32 связей
- `portfolio.client` — `portfolio.savings`: 47 связей
- `portfolio.client` — `portfolio.loanaccount`: 39 связей
- `portfolio.client` — `infrastructure.codes`: 35 связей
- `spm` — `portfolio.client`: 6 связей
- `template` — `command.core`: 10 связей
- `template` — `infrastructure.hooks`: 10 связей
- `template` — `infrastructure.campaigns`: 3 связей
- `infrastructure.campaigns` — `infrastructure.sms`: 28 связей
- `infrastructure.campaigns` — `infrastructure.reportmailingjob`: 18 связей
- `infrastructure.campaigns` — `portfolio.client`: 15 связей
- `investor` — `portfolio.loanaccount`: 44 связей
- `investor` — `portfolio.loanproduct`: 5 связей
- `investor` — `accounting.financialactivityaccount`: 4 связей
- `infrastructure.hooks` — `command.core`: 17 связей
- `infrastructure.hooks` — `portfolio.client`: 4 связей
- `infrastructure.hooks` — `infrastructure.sms`: 3 связей
