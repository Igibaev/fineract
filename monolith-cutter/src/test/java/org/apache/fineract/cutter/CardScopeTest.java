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
package org.apache.fineract.cutter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CardScopeTest {

    private static final String BODY = """
            Шаг: вынести расчёт графика.

            <!-- cutter:allow
            fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/**
            fineract-loan/src/test/java/org/apache/fineract/portfolio/loanaccount/**
            monolith-cutter/spec/**
            docs/*.md
            -->
            Конец.
            """;

    @Test
    void parsesTheAllowBlock() {
        assertEquals(List.of("fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/**",
                "fineract-loan/src/test/java/org/apache/fineract/portfolio/loanaccount/**", "monolith-cutter/spec/**", "docs/*.md"),
                CardScope.globs(BODY));
        assertEquals(List.of(), CardScope.globs("no block here"));
    }

    @Test
    void insideIsPass() {
        CardScope.Result result = CardScope.check(List.of(
                "fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/Loan.java",
                "monolith-cutter/spec/stage-3/REPORT.md", "docs/a.md"), CardScope.globs(BODY));
        assertTrue(result.pass());
        assertEquals("PASS\n", result.text());
    }

    @Test
    void outsideIsFailAndListed() {
        CardScope.Result result = CardScope.check(List.of("docs/sub/b.md", ".github/CODEOWNERS",
                "fineract-loan/src/main/java/org/apache/fineract/portfolio/loanproduct/X.java", "monolith-cutter/spec/x.md"),
                CardScope.globs(BODY));
        assertFalse(result.pass());
        assertEquals(List.of(".github/CODEOWNERS", "docs/sub/b.md", "fineract-loan/src/main/java/org/apache/fineract/portfolio/loanproduct/X.java"),
                result.outside());
        assertTrue(result.text().startsWith("FAIL\noutside card scope: .github/CODEOWNERS\n"));
    }

    @Test
    void doubleStarGlobs() {
        assertTrue(CardScope.check(List.of("a/b/c/d.txt"), List.of("a/**")).pass());
        assertTrue(CardScope.check(List.of("a/d.txt", "a/x/y/d.txt"), List.of("a/**/d.txt")).pass());
        assertFalse(CardScope.check(List.of("a/x/e.txt"), List.of("a/**/d.txt")).pass());
        assertFalse(CardScope.check(List.of("ab/c.txt"), List.of("a/**")).pass());
        assertFalse(CardScope.check(List.of("a/b/c.txt"), List.of("a/*.txt")).pass());
    }
}
