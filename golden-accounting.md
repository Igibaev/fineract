# Сверка карты с эталоном

Кусок: `*`. Коммит монолита: `46c86f42c9ab31868a2ec1e8e172ed2d82065d3f`.

Файл создан командой `stage0` или `measure`, руками не правится.

## Сводка

| Статус | Фактов |
|---|---|
| FOUND | 23 |
| FOUND_OTHER_ORIGIN | 0 |
| MISSING | 28 |
| UNSUPPORTED | 0 |
| Всего | 51 |

## Расхождения

| Факт | Вид | Что | С чем | Статус | Где в карте |
|---|---|---|---|---|---|
| AC-014 | injected_implementation | `org.apache.fineract.accounting.accrual.service.AccrualAccountingWritePlatformServiceImpl` | `org.apache.fineract.portfolio.loanaccount.service.LoanAccrualsProcessingServiceImpl` | MISSING |  |
| AC-015 | injected_implementation | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | `org.apache.fineract.investor.service.AccountingServiceImpl` | MISSING |  |
| AC-016 | injected_implementation | `org.apache.fineract.accounting.glaccount.api.GLAccountsApiResource` | `org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformServiceImpl` | MISSING |  |
| AC-017 | injected_implementation | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorHelperImpl` | `org.apache.fineract.portfolio.account.service.AccountTransfersReadPlatformServiceImpl` | MISSING |  |
| AC-018 | injected_implementation | `org.apache.fineract.accounting.provisioning.service.ProvisioningEntriesWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.organisation.provisioning.service.ProvisioningCriteriaReadPlatformServiceImpl` | MISSING |  |
| AC-019 | injected_implementation | `org.apache.fineract.accounting.rule.api.AccountingRuleApiResource` | `org.apache.fineract.infrastructure.codes.service.CodeValueReadPlatformServiceImpl` | MISSING |  |
| AC-020 | injected_implementation | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | `org.apache.fineract.portfolio.paymentdetail.service.PaymentDetailWritePlatformServiceJpaRepositoryImpl` | MISSING |  |
| AC-021 | injected_implementation | `org.apache.fineract.accounting.closure.api.GLClosuresApiResource` | `org.apache.fineract.organisation.office.service.OfficeReadPlatformServiceImpl` | MISSING |  |
| AC-022 | boundary_allowed_dependency | `fineract-accounting` | `fineract-core` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-023 | boundary_allowed_dependency | `fineract-accounting` | `fineract-command` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-024 | boundary_allowed_dependency | `fineract-accounting` | `fineract-querydsl` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-025 | boundary_forbidden_dependency | `fineract-accounting` | `fineract-charge` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-026 | boundary_forbidden_dependency | `fineract-accounting` | `fineract-loan` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-037 | job_table | `org.apache.fineract.accounting.glaccount.jobs.updatetrialbalancedetails.UpdateTrialBalanceDetailsTasklet` | `m_trial_balance` | MISSING |  |
| AC-038 | job_table | `org.apache.fineract.accounting.jobs.accountrunningbalanceupdate.AccountRunningBalanceUpdateTasklet` | `acc_gl_journal_entry` | MISSING |  |
| AC-039 | injected_implementation | `org.apache.fineract.portfolio.shareaccounts.service.ShareAccountWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | MISSING |  |
| AC-040 | injected_implementation | `org.apache.fineract.portfolio.loanaccount.service.LoanJournalEntryPosterImpl` | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | MISSING |  |
| AC-041 | injected_implementation | `org.apache.fineract.portfolio.savings.service.DepositAccountWriteHelper` | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | MISSING |  |
| AC-042 | injected_implementation | `org.apache.fineract.infrastructure.bulkimport.service.BulkImportWorkbookPopulatorServiceImpl` | `org.apache.fineract.accounting.glaccount.service.GLAccountReadPlatformServiceImpl` | MISSING |  |
| AC-043 | injected_implementation | `org.apache.fineract.organisation.provisioning.service.ProvisioningCriteriaReadPlatformServiceImpl` | `org.apache.fineract.accounting.glaccount.service.GLAccountReadPlatformServiceImpl` | MISSING |  |
| AC-044 | injected_implementation | `org.apache.fineract.portfolio.loanaccount.jobs.generateloanlossprovisioning.GenerateLoanlossProvisioningTasklet` | `org.apache.fineract.accounting.provisioning.service.ProvisioningEntriesWritePlatformServiceJpaRepositoryImpl` | MISSING |  |
| AC-045 | injected_implementation | `org.apache.fineract.portfolio.savings.service.FixedDepositProductWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.accounting.productaccountmapping.service.ProductToGLAccountMappingWritePlatformServiceImpl` | MISSING |  |
| AC-046 | injected_implementation | `org.apache.fineract.portfolio.shareproducts.service.ShareProductWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.accounting.productaccountmapping.service.ProductToGLAccountMappingWritePlatformServiceImpl` | MISSING |  |
| AC-047 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForLoanFactory` | `org.apache.fineract.accounting.journalentry.service.CashBasedAccountingProcessorForLoan` | MISSING |  |
| AC-048 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForSharesFactory` | `org.apache.fineract.accounting.journalentry.service.CashBasedAccountingProcessorForShares` | MISSING |  |
| AC-049 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForSavingsFactory` | `org.apache.fineract.accounting.journalentry.service.CashBasedAccountingProcessorForSavings` | MISSING |  |
| AC-050 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForSavingsFactory` | `org.apache.fineract.accounting.journalentry.service.AccrualBasedAccountingProcessorForSavings` | MISSING |  |
| AC-051 | jpql_entity_use | `org.apache.fineract.portfolio.savings.domain.SavingsAccountRepository` | `acc_product_mapping` | MISSING |  |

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
| AC-001 | entity_table | `GLClosure` | `acc_gl_closure` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/domain/GLClosure.java:36 |
| AC-002 | entity_table | `AccountingRule` | `acc_accounting_rule` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/rule/domain/AccountingRule.java:53 |
| AC-003 | entity_table | `JournalEntry` | `acc_gl_journal_entry` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/journalentry/domain/JournalEntry.java:40 |
| AC-004 | entity_table | `GLAccount` | `acc_gl_account` | FOUND | code at fineract-core/src/main/java/org/apache/fineract/accounting/glaccount/domain/GLAccount.java:43 |
| AC-005 | rest_entry | `GLClosuresApiResource` | `/v1/glclosures` | FOUND | fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/api/GLClosuresApiResource.java |
| AC-006 | rest_entry | `GLAccountsApiResource` | `/v1/glaccounts` | FOUND | fineract-accounting/src/main/java/org/apache/fineract/accounting/glaccount/api/GLAccountsApiResource.java |
| AC-007 | rest_entry | `JournalEntriesApiResource` | `/v1/journalentries` | FOUND | fineract-provider/src/main/java/org/apache/fineract/accounting/journalentry/api/JournalEntriesApiResource.java |
| AC-008 | command_handler | `GLACCOUNT:CREATE` | `CreateGLAccountCommandHandler` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/glaccount/handler/CreateGLAccountCommandHandler.java:31 |
| AC-009 | command_handler | `JOURNALENTRY:CREATE` | `CreateJournalEntryCommandHandler` | FOUND | code at fineract-provider/src/main/java/org/apache/fineract/accounting/journalentry/handler/CreateJournalEntryCommandHandler.java:31 |
| AC-010 | command_handler | `PERIODICACCRUALACCOUNTING:EXECUTE` | `ExecutePeriodicAccrualCommandHandler` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/accrual/handler/ExecutePeriodicAccrualCommandHandler.java:31 |
| AC-011 | module_dependency | `fineract-accounting` | `fineract-core` | FOUND | code at fineract-accounting/dependencies.gradle:27 |
| AC-012 | module_dependency | `fineract-accounting` | `fineract-command` | FOUND | code at fineract-accounting/dependencies.gradle:28 |
| AC-013 | foreign_table_write | `org.apache.fineract.portfolio.savings.service.SavingsSchedularInterestPoster` | `acc_gl_journal_entry` | FOUND | suspected at fineract-savings/src/main/java/org/apache/fineract/portfolio/savings/service/SavingsSchedularInterestPoster.java:275 |
| AC-014 | injected_implementation | `org.apache.fineract.accounting.accrual.service.AccrualAccountingWritePlatformServiceImpl` | `org.apache.fineract.portfolio.loanaccount.service.LoanAccrualsProcessingServiceImpl` | MISSING |  |
| AC-015 | injected_implementation | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | `org.apache.fineract.investor.service.AccountingServiceImpl` | MISSING |  |
| AC-016 | injected_implementation | `org.apache.fineract.accounting.glaccount.api.GLAccountsApiResource` | `org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformServiceImpl` | MISSING |  |
| AC-017 | injected_implementation | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorHelperImpl` | `org.apache.fineract.portfolio.account.service.AccountTransfersReadPlatformServiceImpl` | MISSING |  |
| AC-018 | injected_implementation | `org.apache.fineract.accounting.provisioning.service.ProvisioningEntriesWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.organisation.provisioning.service.ProvisioningCriteriaReadPlatformServiceImpl` | MISSING |  |
| AC-019 | injected_implementation | `org.apache.fineract.accounting.rule.api.AccountingRuleApiResource` | `org.apache.fineract.infrastructure.codes.service.CodeValueReadPlatformServiceImpl` | MISSING |  |
| AC-020 | injected_implementation | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | `org.apache.fineract.portfolio.paymentdetail.service.PaymentDetailWritePlatformServiceJpaRepositoryImpl` | MISSING |  |
| AC-021 | injected_implementation | `org.apache.fineract.accounting.closure.api.GLClosuresApiResource` | `org.apache.fineract.organisation.office.service.OfficeReadPlatformServiceImpl` | MISSING |  |
| AC-022 | boundary_allowed_dependency | `fineract-accounting` | `fineract-core` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-023 | boundary_allowed_dependency | `fineract-accounting` | `fineract-command` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-024 | boundary_allowed_dependency | `fineract-accounting` | `fineract-querydsl` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-025 | boundary_forbidden_dependency | `fineract-accounting` | `fineract-charge` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-026 | boundary_forbidden_dependency | `fineract-accounting` | `fineract-loan` | MISSING | карта не хранит правил границ из тестов монолита |
| AC-027 | typed_command_handler | `org.apache.fineract.accounting.closure.command.GLClosureCreateCommand` | `org.apache.fineract.accounting.closure.handler.GLClosureCreateCommandHandler` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/handler/GLClosureCreateCommandHandler.java:35 |
| AC-028 | typed_command_dispatch | `org.apache.fineract.accounting.closure.api.GLClosuresApiResource` | `org.apache.fineract.accounting.closure.command.GLClosureCreateCommand` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/api/GLClosuresApiResource.java:138 |
| AC-029 | typed_command_handler | `org.apache.fineract.accounting.closure.command.GLClosureUpdateCommand` | `org.apache.fineract.accounting.closure.handler.GLClosureUpdateCommandHandler` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/handler/GLClosureUpdateCommandHandler.java:35 |
| AC-030 | typed_command_dispatch | `org.apache.fineract.accounting.closure.api.GLClosuresApiResource` | `org.apache.fineract.accounting.closure.command.GLClosureUpdateCommand` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/api/GLClosuresApiResource.java:156 |
| AC-031 | typed_command_handler | `org.apache.fineract.accounting.closure.command.GLClosureDeleteCommand` | `org.apache.fineract.accounting.closure.handler.GLClosureDeleteCommandHandler` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/handler/GLClosureDeleteCommandHandler.java:35 |
| AC-032 | typed_command_dispatch | `org.apache.fineract.accounting.closure.api.GLClosuresApiResource` | `org.apache.fineract.accounting.closure.command.GLClosureDeleteCommand` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/closure/api/GLClosuresApiResource.java:170 |
| AC-033 | background_job | `org.apache.fineract.accounting.glaccount.jobs.updatetrialbalancedetails.UpdateTrialBalanceDetailsTasklet` | `tasklet` | FOUND | tasklet |
| AC-034 | background_job | `org.apache.fineract.accounting.jobs.accountrunningbalanceupdate.AccountRunningBalanceUpdateTasklet` | `tasklet` | FOUND | tasklet |
| AC-035 | job_name_use | `org.apache.fineract.accounting.glaccount.jobs.updatetrialbalancedetails.UpdateTrialBalanceDetailsConfig` | `UPDATE_TRIAL_BALANCE_DETAILS` | FOUND | code at fineract-accounting/src/main/java/org/apache/fineract/accounting/glaccount/jobs/updatetrialbalancedetails/UpdateTrialBalanceDetailsConfig.java:49 |
| AC-036 | job_name_use | `org.apache.fineract.accounting.jobs.accountrunningbalanceupdate.AccountRunningBalanceUpdateConfig` | `ACCOUNTING_RUNNING_BALANCE_UPDATE` | FOUND | code at fineract-provider/src/main/java/org/apache/fineract/accounting/jobs/accountrunningbalanceupdate/AccountRunningBalanceUpdateConfig.java:45 |
| AC-037 | job_table | `org.apache.fineract.accounting.glaccount.jobs.updatetrialbalancedetails.UpdateTrialBalanceDetailsTasklet` | `m_trial_balance` | MISSING |  |
| AC-038 | job_table | `org.apache.fineract.accounting.jobs.accountrunningbalanceupdate.AccountRunningBalanceUpdateTasklet` | `acc_gl_journal_entry` | MISSING |  |
| AC-039 | injected_implementation | `org.apache.fineract.portfolio.shareaccounts.service.ShareAccountWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | MISSING |  |
| AC-040 | injected_implementation | `org.apache.fineract.portfolio.loanaccount.service.LoanJournalEntryPosterImpl` | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | MISSING |  |
| AC-041 | injected_implementation | `org.apache.fineract.portfolio.savings.service.DepositAccountWriteHelper` | `org.apache.fineract.accounting.journalentry.service.JournalEntryWritePlatformServiceImpl` | MISSING |  |
| AC-042 | injected_implementation | `org.apache.fineract.infrastructure.bulkimport.service.BulkImportWorkbookPopulatorServiceImpl` | `org.apache.fineract.accounting.glaccount.service.GLAccountReadPlatformServiceImpl` | MISSING |  |
| AC-043 | injected_implementation | `org.apache.fineract.organisation.provisioning.service.ProvisioningCriteriaReadPlatformServiceImpl` | `org.apache.fineract.accounting.glaccount.service.GLAccountReadPlatformServiceImpl` | MISSING |  |
| AC-044 | injected_implementation | `org.apache.fineract.portfolio.loanaccount.jobs.generateloanlossprovisioning.GenerateLoanlossProvisioningTasklet` | `org.apache.fineract.accounting.provisioning.service.ProvisioningEntriesWritePlatformServiceJpaRepositoryImpl` | MISSING |  |
| AC-045 | injected_implementation | `org.apache.fineract.portfolio.savings.service.FixedDepositProductWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.accounting.productaccountmapping.service.ProductToGLAccountMappingWritePlatformServiceImpl` | MISSING |  |
| AC-046 | injected_implementation | `org.apache.fineract.portfolio.shareproducts.service.ShareProductWritePlatformServiceJpaRepositoryImpl` | `org.apache.fineract.accounting.productaccountmapping.service.ProductToGLAccountMappingWritePlatformServiceImpl` | MISSING |  |
| AC-047 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForLoanFactory` | `org.apache.fineract.accounting.journalentry.service.CashBasedAccountingProcessorForLoan` | MISSING |  |
| AC-048 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForSharesFactory` | `org.apache.fineract.accounting.journalentry.service.CashBasedAccountingProcessorForShares` | MISSING |  |
| AC-049 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForSavingsFactory` | `org.apache.fineract.accounting.journalentry.service.CashBasedAccountingProcessorForSavings` | MISSING |  |
| AC-050 | bean_by_name | `org.apache.fineract.accounting.journalentry.service.AccountingProcessorForSavingsFactory` | `org.apache.fineract.accounting.journalentry.service.AccrualBasedAccountingProcessorForSavings` | MISSING |  |
| AC-051 | jpql_entity_use | `org.apache.fineract.portfolio.savings.domain.SavingsAccountRepository` | `acc_product_mapping` | MISSING |  |

