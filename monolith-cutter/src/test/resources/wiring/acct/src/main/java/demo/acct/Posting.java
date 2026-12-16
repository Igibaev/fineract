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
package demo.acct;

import demo.loan.Loan;
import demo.loan.LoanRepository;
import demo.loan.LoanService;
import demo.loan.Pricing;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Service
public class Posting {

    private final LoanService loanService;
    private final Pricing anyPricing;
    @Qualifier("tiered")
    private Pricing tieredPricing;
    private final LoanRepository loanRepository;
    private final Notifier notifier;

    public Posting(LoanService loanService, Pricing anyPricing, LoanRepository loanRepository, Notifier notifier) {
        this.loanService = loanService;
        this.anyPricing = anyPricing;
        this.loanRepository = loanRepository;
        this.notifier = notifier;
    }

    public void post(Long id) {
        Loan loan = loanService.find(id);
        notifier.tell("posted " + anyPricing.price(loan) + tieredPricing.price(loan));
        this.loanRepository.delete(loan);
    }
}
