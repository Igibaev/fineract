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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Срез 4, T4.1: проверка границ в PR на картах всего монолита. Учебный монолит {@code wiring}, граница — кусок
 * {@code demo.loan} с таблицей {@code m_w_loan}. Ожидания выписаны руками по засеянным файлам.
 */
class PrCheckTest {

    static final Boundary LOAN = new Boundary("draft", "demo.loan", Set.of("m_w_loan"), Set.of());

    /** Новый класс в куске acct: внедряет сервис займов и пишет в таблицу займов через чужой репозиторий. */
    static final String REFUNDS = """
            package demo.acct;

            import demo.loan.LoanRepository;
            import demo.loan.LoanService;
            import org.springframework.stereotype.Service;

            @Service
            public class Refunds {

                private final LoanService loanService;
                private final LoanRepository loanRepository;

                public Refunds(LoanService loanService, LoanRepository loanRepository) {
                    this.loanService = loanService;
                    this.loanRepository = loanRepository;
                }

                public void refund(Long id) {
                    loanRepository.save(loanService.find(id));
                }
            }
            """;

    /** Вторая реализация LoanService внутри куска loan. */
    static final String SECOND_IMPL = """
            package demo.loan;

            import org.springframework.stereotype.Service;

            @Service
            public class CachedLoanService implements LoanService {

                @Override
                public Loan find(Long id) {
                    return null;
                }
            }
            """;

    static MapFile map(Path repo, Path dir, String name) throws IOException {
        Path file = dir.resolve(name + ".json");
        Files.writeString(file, MapBuilder.buildWhole(repo, WholeMapTest.config(), COMMIT).toJson());
        return MapFile.read(file);
    }

    static Path seeded(Path dir, String name, String file, String text) throws IOException {
        Path repo = FixtureTest.copy(SpringWiringTest.wiring(), dir.resolve(name));
        Files.writeString(repo.resolve(file), text);
        return repo;
    }

    private static Set<String> brief(List<CodeMap.Edge> edges) {
        Set<String> result = new TreeSet<>();
        edges.forEach(e -> result.add(FixtureTest.brief(e)));
        return result;
    }

    @Test
    void injectionAndForeignRepositoryWriteAreNewCrossings(@TempDir Path dir) throws IOException {
        MapFile base = map(SpringWiringTest.wiring(), dir, "base");
        MapFile head = map(seeded(dir, "head", "acct/src/main/java/demo/acct/Refunds.java", REFUNDS), dir, "head");
        // Руками: два импорта типов куска loan, внедрение единственной реализации LoanService, save на поле-репозитории.
        assertEquals(Set.of("depends_on class:demo.acct.Refunds -> class:demo.loan.LoanService (code)",
                "depends_on class:demo.acct.Refunds -> class:demo.loan.LoanRepository (code)",
                "injects class:demo.acct.Refunds -> class:demo.loan.LoanServiceImpl (code)",
                "accesses_table class:demo.acct.Refunds -> table:m_w_loan (code)"), brief(BoundaryDiff.newCrossings(base, head, LOAN)));
    }

    @Test
    void secondImplementationGivesOnlyTheNewSuspectedInjection(@TempDir Path dir) throws IOException {
        MapFile base = map(SpringWiringTest.wiring(), dir, "base");
        MapFile head = map(seeded(dir, "head", "loan/src/main/java/demo/loan/CachedLoanService.java", SECOND_IMPL), dir, "head");
        // Posting -> LoanServiceImpl стала suspected вместо code: концы и вид те же, это не новая связь.
        assertEquals(Set.of("injects class:demo.acct.Posting -> class:demo.loan.CachedLoanService (suspected)"),
                brief(BoundaryDiff.newCrossings(base, head, LOAN)));
    }

    @Test
    void historyDuplicatesAndRepositoryDeclarationsAreNotRuleLinks() {
        CodeMap.Edge dup = new CodeMap.Edge("class:demo.acct.A", "class:demo.loan.B", "duplicates", CodeMap.Origin.CODE, "a/A.java", 1,
                Map.of());
        CodeMap.Edge together = new CodeMap.Edge("class:demo.acct.A", "class:demo.loan.B", "changes_with", CodeMap.Origin.HISTORY,
                "a/A.java", 0, Map.of());
        CodeMap.Edge declaration = new CodeMap.Edge("class:demo.acct.LoanCopyRepository", "table:m_w_loan", "accesses_table",
                CodeMap.Origin.CODE, "a/R.java", 3, Map.of("via", "spring-data-repository"));
        CodeMap.Edge write = new CodeMap.Edge("class:demo.acct.A", "table:m_w_loan", "accesses_table", CodeMap.Origin.CODE, "a/A.java", 9,
                Map.of("via", "repository-call", "access", "write"));
        MapFile base = new MapFile("(whole)", "base", new TreeMap<>(), List.of());
        MapFile head = new MapFile("(whole)", "head", new TreeMap<>(), List.of(dup, together, declaration, write));
        assertEquals(List.of(write), BoundaryDiff.newCrossings(base, head, LOAN));
    }

    private static PrCheck.Result failed(Path dir, boolean blocking) throws IOException {
        MapFile base = map(SpringWiringTest.wiring(), dir, "base");
        MapFile head = map(seeded(dir, "head", "acct/src/main/java/demo/acct/Refunds.java", REFUNDS), dir, "head");
        return PrCheck.evaluate(base, head, List.of(LOAN), blocking, new PrCheck.Links("Igibaev/fineract", "abc123"));
    }

    @Test
    void commentStartsWithPlainSentenceThenDiagramThenTableAndLimitsLast(@TempDir Path dir) throws IOException {
        PrCheck.Result result = failed(dir, false);
        assertEquals(PrCheck.Status.FAIL, result.status());
        assertEquals("neutral", result.conclusion());
        String md = result.comment();
        List<String> lines = md.lines().filter(l -> !l.isBlank() && !l.startsWith("<!--")).toList();
        assertEquals("Этот PR добавляет 4 новые связи между кусками `acct` и `loan`.", lines.get(0));
        int mermaid = md.indexOf("```mermaid");
        int table = md.indexOf("| Что | Откуда | Куда | Где в коде |");
        assertTrue(mermaid > 0 && table > mermaid, md);
        assertTrue(md.contains("acct[\"acct\"] -->|\"4 новые связи\"| loan[\"loan\"]"), md);
        assertTrue(md.contains("| пишет в таблицу через чужой репозиторий | `Refunds` | таблица `m_w_loan` | "
                + "[acct/src/main/java/demo/acct/Refunds.java:19](https://github.com/Igibaev/fineract/blob/abc123/acct/src/main/java/demo/acct/Refunds.java#L19) |"),
                md);
        assertTrue(md.contains("| получает реализацию через Spring | `Refunds` | `LoanServiceImpl` |"), md);
        assertTrue(md.contains("черновик"), md);
        assertTrue(lines.get(lines.size() - 1).startsWith("Ограничения:"), lines.get(lines.size() - 1));
        assertTrue(md.startsWith(PrCheck.MARKER), md);
    }

    @Test
    void blockingConfigTurnsTheSameResultIntoFailure(@TempDir Path dir) throws IOException {
        assertEquals("failure", failed(dir, true).conclusion());
    }

    @Test
    void realConfigIsNotBlockingTestConfigIs() throws IOException {
        assertEquals(false, CutterConfig.read(Path.of("cutter.yaml")).prCheckBlocking());
        assertEquals(true, WholeMapTest.config().prCheckBlocking());
    }

    @Test
    void noNewCrossingsIsPassWithoutComment(@TempDir Path dir) throws IOException {
        MapFile base = map(SpringWiringTest.wiring(), dir, "base");
        PrCheck.Result result = PrCheck.evaluate(base, base, List.of(LOAN), false, new PrCheck.Links("o/r", "abc"));
        assertEquals(PrCheck.Status.PASS, result.status());
        assertEquals("success", result.conclusion());
        assertEquals("", result.comment());
    }

    @Test
    void blockedIsNeverSilentAndFailsWhenBlocking() {
        PrCheck.Result blocked = PrCheck.blocked("кандидат слияния недоступен", false);
        assertEquals(PrCheck.Status.BLOCKED, blocked.status());
        assertEquals("neutral", blocked.conclusion());
        assertTrue(blocked.comment().contains("не значит, что новых связей нет"), blocked.comment());
        assertEquals("failure", PrCheck.blocked("x", true).conclusion());
    }

    @Test
    void invalidIsAlwaysFailureEvenWhenNotBlocking() {
        PrCheck.Result invalid = PrCheck.invalid("карта не построилась", false);
        assertEquals(PrCheck.Status.INVALID, invalid.status());
        assertEquals("failure", invalid.conclusion());
        assertEquals("", invalid.comment());
        assertEquals("failure", PrCheck.invalid("x", true).conclusion());
    }

    @Test
    void namesFromThePrAreEscaped() {
        // Путь и имя класса пишет автор PR: ни ссылки, ни упоминания, ни выхода из ячейки таблицы.
        CodeMap.Edge e = new CodeMap.Edge("class:demo.acct.A`|[x](http://evil)", "class:demo.loan.B", "depends_on", CodeMap.Origin.CODE,
                "acct/[x](http:/evil) @owner|.java", 3, Map.of());
        MapFile base = new MapFile("(whole)", "base", new TreeMap<>(), List.of());
        MapFile head = new MapFile("(whole)", "head", new TreeMap<>(), List.of(e));
        String md = PrCheck.evaluate(base, head, List.of(LOAN), false, new PrCheck.Links("o/r", "abc")).comment();
        String row = md.lines().filter(l -> l.startsWith("| использует класс")).findFirst().orElseThrow();
        assertTrue(row.contains("`A'\\|[x](http://evil)`"), row);
        assertTrue(row.contains("[acct/\\[x\\]\\(http:/evil\\) \\@owner\\|.java:3]"), row);
        assertTrue(row.contains("(https://github.com/o/r/blob/abc/acct/%5Bx%5D%28http%3A/evil%29%20%40owner%7C.java#L3)"), row);
        assertEquals("`a\\|b'c`", PrCheck.code("a|b`c"));
    }

    @Test
    void manyPairsAndRussianPlurals() {
        assertEquals("1 новую связь", PrCheck.links(1));
        assertEquals("2 новые связи", PrCheck.links(2));
        assertEquals("5 новых связей", PrCheck.links(5));
        assertEquals("11 новых связей", PrCheck.links(11));
        assertEquals("21 новую связь", PrCheck.links(21));
        assertEquals("1 новая связь", PrCheck.linksNominative(1));
        assertEquals("4 новые связи", PrCheck.linksNominative(4));
    }

    @Test
    void longListIsCutWithCount() {
        List<CodeMap.Edge> edges = new ArrayList<>();
        for (int i = 0; i < PrCheck.MAX_ROWS + 7; i++) {
            edges.add(new CodeMap.Edge("class:demo.acct.A" + i, "class:demo.loan.B", "depends_on", CodeMap.Origin.CODE, "a/A.java", i,
                    Map.of()));
        }
        MapFile base = new MapFile("(whole)", "base", new TreeMap<>(), List.of());
        MapFile head = new MapFile("(whole)", "head", new TreeMap<>(), edges);
        String md = PrCheck.evaluate(base, head, List.of(LOAN), false, new PrCheck.Links("o/r", "abc")).comment();
        assertTrue(md.contains("И ещё 7 связей — полный список в job summary проверки."), md);
        assertEquals(PrCheck.MAX_ROWS, md.lines().filter(l -> l.startsWith("| использует класс |")).count(), md);
    }
}
