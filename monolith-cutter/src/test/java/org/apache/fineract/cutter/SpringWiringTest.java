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

import static org.apache.fineract.cutter.FixtureTest.COMMIT;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Срез 3f: связи Spring на учебном монолите {@code wiring}. Ожидания посчитаны руками по его файлам:
 *
 * <pre>
 * Posting.loanService: LoanService      — одна реализация LoanServiceImpl (@Service)          → injects code
 * Posting.anyPricing: Pricing           — две реализации FlatPricing, TieredPricing           → injects suspected к обеим
 * Posting.tieredPricing @Qualifier      — бин "tiered" = TieredPricing                         → injects code
 * Posting(..., Notifier)                — MailNotifier без стереотипа, создан в @Bean AcctConfig → injects code
 * LoanRepository                        — интерфейс без бина-реализации                        → нет injects
 * Posting this.loanRepository.delete, LoanServiceImpl loanRepository.save                      → accesses_table к m_w_loan
 * </pre>
 */
class SpringWiringTest {

    static Path wiring() {
        return FixtureTest.resource("/wiring");
    }

    private static Set<String> edges(CodeMap map) {
        Set<String> result = new TreeSet<>();
        map.edges().stream().filter(e -> e.kind().equals("injects") || "repository-call".equals(e.attrs().get("via")))
                .forEach(e -> result.add(FixtureTest.brief(e)));
        return result;
    }

    @Test
    void injectionsAndRepositoryWrites() throws IOException {
        Set<String> edges = edges(MapBuilder.buildWhole(wiring(), WholeMapTest.config(), COMMIT));
        assertEquals(Set.of("injects class:demo.acct.Posting -> class:demo.loan.LoanServiceImpl (code)",
                "injects class:demo.acct.Posting -> class:demo.loan.FlatPricing (suspected)",
                "injects class:demo.acct.Posting -> class:demo.loan.TieredPricing (suspected)",
                "injects class:demo.acct.Posting -> class:demo.loan.TieredPricing (code)",
                "injects class:demo.acct.Posting -> class:demo.acct.MailNotifier (code)",
                "accesses_table class:demo.acct.Posting -> table:m_w_loan (code)",
                "accesses_table class:demo.loan.LoanServiceImpl -> table:m_w_loan (code)"), edges);
    }

    private static Set<String> seeded(Path dir, String file, String from, String to) throws IOException {
        Path repo = FixtureTest.copy(wiring(), dir.resolve("repo"));
        Path path = repo.resolve(file);
        String text = Files.readString(path);
        Files.writeString(path, text.replace(from, to));
        return edges(MapBuilder.buildWhole(repo, WholeMapTest.config(), COMMIT));
    }

    @Test
    void seededDefectWithoutStereotypeNoInjection(@TempDir Path dir) throws IOException {
        Set<String> edges = seeded(dir, "loan/src/main/java/demo/loan/LoanServiceImpl.java", "@Service\n", "\n");
        assertEquals(false, edges.contains("injects class:demo.acct.Posting -> class:demo.loan.LoanServiceImpl (code)"), edges.toString());
    }

    @Test
    void seededDefectWithoutBeanMethodNoInjection(@TempDir Path dir) throws IOException {
        Set<String> edges = seeded(dir, "acct/src/main/java/demo/acct/AcctConfig.java", "@Bean\n", "\n");
        assertEquals(false, edges.contains("injects class:demo.acct.Posting -> class:demo.acct.MailNotifier (code)"), edges.toString());
    }

    @Test
    void seededDefectWithoutWriteCallNoTableAccess(@TempDir Path dir) throws IOException {
        Set<String> edges = seeded(dir, "acct/src/main/java/demo/acct/Posting.java", "this.loanRepository.delete(loan);", "");
        assertEquals(false, edges.contains("accesses_table class:demo.acct.Posting -> table:m_w_loan (code)"), edges.toString());
    }
}
