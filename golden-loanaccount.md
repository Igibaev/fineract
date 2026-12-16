# Сверка карты с эталоном

Кусок: `*`. Коммит монолита: `93168f2a4b28f836ecf6b6ac6558a65ef27fe1db`.

Файл создан командой `stage0` или `measure`, руками не правится.

## Сводка

| Статус | Фактов |
|---|---|
| FOUND | 50 |
| FOUND_OTHER_ORIGIN | 0 |
| MISSING | 0 |
| UNSUPPORTED | 0 |
| Всего | 50 |

## Расхождения

Расхождений с эталоном нет.

## Проблемы разбора, о которых сообщила карта

- @Table without resolvable name: org.apache.fineract.command.jdbc.store.domain.CommandEntity
- @Table without resolvable name: org.apache.fineract.infrastructure.documentmanagement.domain.Document
- @Table without resolvable name: org.apache.fineract.infrastructure.documentmanagement.domain.Image
- command dispatched but no @CommandType handler found: command:CENTER:ACTIVATE
- command dispatched but no @CommandType handler found: command:DATATABLE:CREATE
- command dispatched but no @CommandType handler found: command:DATATABLE:DELETE
- command dispatched but no @CommandType handler found: command:DATATABLE:REGISTER
- command dispatched but no @CommandType handler found: command:DATATABLE:UPDATE
- command dispatched but no @CommandType handler found: command:DISBURSEMENTDETAIL:UPDATE
- command dispatched but no @CommandType handler found: command:GROUP:ACTIVATE
- command dispatched but no @CommandType handler found: command:GROUP:ASSOCIATECLIENTS
- command dispatched but no @CommandType handler found: command:INTEREST_PAUSE:CREATE
- command dispatched but no @CommandType handler found: command:INTEREST_PAUSE:DELETE
- command dispatched but no @CommandType handler found: command:INTEREST_PAUSE:UPDATE
- command dispatched but no @CommandType handler found: command:SURVEY:REGISTER
- command dispatched but no @CommandType handler found: command:WORKINGCAPITALLOAN:UPDATEDISCOUNT
- table without createTable in Liquibase changelogs: m_deposit_account_interest_incentives
- table without createTable in Liquibase changelogs: m_loan_installment_delinquency_tag

## Все факты

| Факт | Вид | Что | С чем | Статус | Где в карте |
|---|---|---|---|---|---|
| LA-001 | module_dependency | `fineract-loan` | `fineract-core` | FOUND | code at fineract-loan/dependencies.gradle:27 |
| LA-002 | module_dependency | `fineract-loan` | `fineract-command` | FOUND | code at fineract-loan/dependencies.gradle:28 |
| LA-003 | module_dependency | `fineract-loan` | `fineract-cob` | FOUND | code at fineract-loan/dependencies.gradle:29 |
| LA-004 | module_dependency | `fineract-loan` | `fineract-accounting` | FOUND | code at fineract-loan/dependencies.gradle:30 |
| LA-005 | module_dependency | `fineract-loan` | `fineract-charge` | FOUND | code at fineract-loan/dependencies.gradle:31 |
| LA-006 | module_dependency | `fineract-loan` | `fineract-rates` | FOUND | code at fineract-loan/dependencies.gradle:32 |
| LA-007 | module_dependency | `fineract-loan` | `fineract-tax` | FOUND | code at fineract-loan/dependencies.gradle:33 |
| LA-008 | module_dependency | `fineract-loan` | `fineract-fund` | FOUND | code at fineract-loan/dependencies.gradle:34 |
| LA-009 | module_dependency | `fineract-loan` | `fineract-savings` | FOUND | code at fineract-loan/dependencies.gradle:35 |
| LA-010 | module_dependency | `fineract-loan` | `fineract-querydsl` | FOUND | code at fineract-loan/dependencies.gradle:36 |
| LA-011 | entity_table | `Loan` | `m_loan` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/Loan.java:90 |
| LA-012 | entity_table | `LoanTransaction` | `m_loan_transaction` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/LoanTransaction.java:62 |
| LA-013 | entity_table | `LoanCharge` | `m_loan_charge` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/LoanCharge.java:66 |
| LA-014 | entity_table | `LoanRepaymentScheduleInstallment` | `m_loan_repayment_schedule` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/LoanRepaymentScheduleInstallment.java:54 |
| LA-015 | entity_table | `LoanDisbursementDetails` | `m_loan_disbursement_detail` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/LoanDisbursementDetails.java:36 |
| LA-016 | entity_table | `LoanTopupDetails` | `m_loan_topup` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/LoanTopupDetails.java:30 |
| LA-017 | entity_table | `LoanCollateralManagement` | `m_loan_collateral_management` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/LoanCollateralManagement.java:32 |
| LA-018 | entity_table | `LoanRescheduleRequest` | `m_loan_reschedule_request` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/rescheduleloan/domain/LoanRescheduleRequest.java:43 |
| LA-019 | entity_table | `Guarantor` | `m_guarantor` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/guarantor/domain/Guarantor.java:43 |
| LA-020 | entity_table | `GroupLoanIndividualMonitoringAccount` | `glim_accounts` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/GroupLoanIndividualMonitoringAccount.java:35 |
| LA-021 | table_created_in | `m_loan` | `fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml` | FOUND | fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml:1995 |
| LA-022 | table_created_in | `m_loan_charge` | `fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml` | FOUND | fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml:2236 |
| LA-023 | table_created_in | `m_loan_repayment_schedule` | `fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml` | FOUND | fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml:2498 |
| LA-024 | table_created_in | `m_loan_transaction` | `fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml` | FOUND | fineract-provider/src/main/resources/db/changelog/tenant/parts/0001_initial_schema.xml:2695 |
| LA-025 | rest_entry | `LoansApiResource` | `/v1/loans` | FOUND | fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/LoansApiResource.java |
| LA-026 | rest_entry | `LoanTransactionsApiResource` | `/v1/loans` | FOUND | fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/LoanTransactionsApiResource.java |
| LA-027 | rest_entry | `LoanChargesApiResource` | `/v1/loans` | FOUND | fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/LoanChargesApiResource.java |
| LA-028 | rest_entry | `BulkLoansApiResource` | `/v1/loans/loanreassignment` | FOUND | fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/BulkLoansApiResource.java |
| LA-029 | rest_entry | `InternalLoanInformationApiResource` | `/v1/internal/loan` | FOUND | fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/InternalLoanInformationApiResource.java |
| LA-030 | rest_entry | `LoansPointInTimeApiResource` | `/v1/loans/at-date` | FOUND | fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/pointintime/LoansPointInTimeApiResource.java |
| LA-031 | rest_entry | `RescheduleLoansApiResource` | `/v1/rescheduleloans` | FOUND | fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/rescheduleloan/api/RescheduleLoansApiResource.java |
| LA-032 | rest_entry | `GuarantorsApiResource` | `/v1/loans/{loanId}/guarantors` | FOUND | fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/guarantor/api/GuarantorsApiResource.java |
| LA-033 | rest_entry | `LoanBuyDownFeeApiResource` | `/v1/loans` | FOUND | fineract-progressive-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/api/LoanBuyDownFeeApiResource.java |
| LA-034 | rest_entry | `PayoffSchedulePreviewApiResource` | `/v1/payoff-schedule-preview` | FOUND | fineract-progressive-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/payoffpreview/api/PayoffSchedulePreviewApiResource.java |
| LA-035 | command_handler | `LOAN:DISBURSE` | `DisburseLoanCommandHandler` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/handler/DisburseLoanCommandHandler.java:35 |
| LA-036 | command_handler | `LOAN:REPAYMENT` | `LoanRepaymentCommandHandler` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/handler/LoanRepaymentCommandHandler.java:36 |
| LA-037 | command_handler | `LOAN:UPDATE` | `LoanApplicationModificationCommandHandler` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/handler/LoanApplicationModificationCommandHandler.java:32 |
| LA-038 | command_handler | `LOAN:FORECLOSURE` | `ForeClosureCommandHandler` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/handler/ForeClosureCommandHandler.java:31 |
| LA-039 | command_handler | `LOAN:GOODWILLCREDIT` | `LoanGoodwillCreditCommandHandler` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/handler/LoanGoodwillCreditCommandHandler.java:36 |
| LA-040 | command_handler | `LOAN:BUYDOWNFEE` | `AddBuyDownFeeCommandHandler` | FOUND | code at fineract-progressive-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/handler/AddBuyDownFeeCommandHandler.java:35 |
| LA-041 | command_handler | `LOAN:CAPITALIZEDINCOME` | `AddCapitalizedIncomeCommandHandler` | FOUND | code at fineract-progressive-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/handler/AddCapitalizedIncomeCommandHandler.java:35 |
| LA-042 | command_handler | `LOAN:BUYBACK` | `BuybackLoanFromExternalAssetOwnerHandler` | FOUND | code at fineract-investor/src/main/java/org/apache/fineract/investor/service/BuybackLoanFromExternalAssetOwnerHandler.java:30 |
| LA-043 | command_handler | `LOAN:SALE` | `SaleLoanToExternalAssetOwnerHandler` | FOUND | code at fineract-investor/src/main/java/org/apache/fineract/investor/service/SaleLoanToExternalAssetOwnerHandler.java:30 |
| LA-044 | command_handler | `LOAN:CANCEL` | `CancelTransactionFromExternalAssetOwnerHandler` | FOUND | code at fineract-investor/src/main/java/org/apache/fineract/investor/service/CancelTransactionFromExternalAssetOwnerHandler.java:30 |
| LA-045 | command_dispatch | `LoansApiResource` | `CommandWrapperBuilder.createLoanApplication` | FOUND | code at fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/LoansApiResource.java:593 |
| LA-046 | command_dispatch | `LoansApiResource` | `CommandWrapperBuilder.deleteLoanApplication` | FOUND | code at fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/LoansApiResource.java:1356 |
| LA-047 | command_dispatch | `LoansApiResource` | `CommandWrapperBuilder.recoverFromGuarantor` | FOUND | code at fineract-provider/src/main/java/org/apache/fineract/portfolio/loanaccount/api/LoansApiResource.java:1390 |
| LA-048 | foreign_table_write | `UpdateNpaTasklet` | `m_loan` | FOUND | suspected at fineract-provider/src/main/java/org/apache/fineract/infrastructure/jobs/service/updatenpa/UpdateNpaTasklet.java:51 |
| LA-049 | foreign_table_write | `UpdateNpaTasklet` | `m_loan` | FOUND | suspected at fineract-provider/src/main/java/org/apache/fineract/infrastructure/jobs/service/updatenpa/UpdateNpaTasklet.java:51 |
| LA-050 | class_dependency | `org.apache.fineract.portfolio.loanaccount.domain.Loan` | `org.apache.fineract.portfolio.client.domain.Client` | FOUND | code at fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/Loan.java:127 |

