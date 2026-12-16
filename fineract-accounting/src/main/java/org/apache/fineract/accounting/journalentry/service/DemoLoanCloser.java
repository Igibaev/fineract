/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.accounting.journalentry.service;

import org.apache.fineract.portfolio.loanaccount.domain.Loan;
import org.apache.fineract.portfolio.loanaccount.domain.LoanRepository;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransaction;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransactionRepository;
import org.apache.fineract.portfolio.loanaccount.service.LoanWritePlatformService;
import org.springframework.stereotype.Service;

/**
 * DEMO, не сливать. Засеянное нарушение границы займов для показа проверки границ (срез 4, T4.1): бухгалтерия получает
 * сервис займов через Spring и пишет в таблицу займов через чужой репозиторий.
 */
@Service
public class DemoLoanCloser {

    private final LoanWritePlatformService loanWritePlatformService;
    private final LoanRepository loanRepository;
    private final LoanTransactionRepository loanTransactionRepository;

    public DemoLoanCloser(LoanWritePlatformService loanWritePlatformService, LoanRepository loanRepository,
            LoanTransactionRepository loanTransactionRepository) {
        this.loanWritePlatformService = loanWritePlatformService;
        this.loanRepository = loanRepository;
        this.loanTransactionRepository = loanTransactionRepository;
    }

    public void close(Loan loan) {
        loanRepository.save(loan);
    }

    public void drop(LoanTransaction transaction) {
        loanTransactionRepository.delete(transaction);
    }
}
