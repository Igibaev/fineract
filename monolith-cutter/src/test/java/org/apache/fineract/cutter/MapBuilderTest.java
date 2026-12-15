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
import static org.apache.fineract.cutter.FixtureTest.PIECE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapBuilderTest {

    private static final String LOAN = "class:demo.loan.domain.Loan";
    private static final String LOAN_REPOSITORY = "class:demo.loan.domain.LoanRepository";
    private static final String LOAN_RESOURCE = "class:demo.loan.api.LoanResource";
    private static final String REPAY_HANDLER = "class:demo.loan.handler.RepayLoanHandler";
    private static final String CREATE_HANDLER = "class:demo.ops.CreateLoanHandler";
    private static final String SQL_JOB = "class:demo.ops.LoanSqlJob";
    private static final String BATCH = "class:demo.ops.LoanBatch";
    private static final String TABLE = "table:m_demo_loan";

    /**
     * Ожидаемые связи выписаны руками по правилам брифа среза 1, по чтению исходников учебного монолита, а не по
     * выводу построителя.
     */
    private static final Set<String> EXPECTED_EDGES = new TreeSet<>(Set.of(
            // project(':x') в dependencies.gradle модуля куска, обычная и многострочная запись
            "module_depends_on module:loan -> module:core (code)",
            "module_depends_on module:loan -> module:ext/ops (code)",
            // @Table на сущности куска
            "maps_table " + LOAN + " -> " + TABLE + " (code)",
            // extends JpaRepository<Loan, ...>
            "accesses_table " + LOAN_REPOSITORY + " -> " + TABLE + " (code)",
            // SQL в строке и текстовом блоке вне куска; "update loan now" — не таблица
            "sql_write " + SQL_JOB + " -> " + TABLE + " (suspected)",
            "sql_read " + SQL_JOB + " -> " + TABLE + " (suspected)",
            // JAX-RS: @Path класса и методы @GET и @POST @Path
            "handled_by rest:GET /v1/loans -> " + LOAN_RESOURCE + " (code)",
            "handled_by rest:POST /v1/loans/{id}/repay -> " + LOAN_RESOURCE + " (code)",
            // цепочка от new CommandWrapperBuilder() в куске и от переменной этого типа вне куска
            "dispatches_command " + LOAN_RESOURCE + " -> command:LOAN:REPAY (code)",
            "dispatches_command " + BATCH + " -> command:LOAN:CREATE (code)",
            // @CommandType: литералы в куске, константы и статический импорт вне куска
            "handled_by command:LOAN:REPAY -> " + REPAY_HANDLER + " (code)",
            "handled_by command:LOAN:CREATE -> " + CREATE_HANDLER + " (code)",
            // имена типов и аннотаций, хотя бы один конец в куске
            "depends_on " + LOAN_REPOSITORY + " -> " + LOAN + " (code)",
            "depends_on " + LOAN_RESOURCE + " -> class:demo.infra.CommandWrapperBuilder (code)",
            "depends_on " + REPAY_HANDLER + " -> class:demo.infra.CommandType (code)",
            "depends_on " + CREATE_HANDLER + " -> " + LOAN_REPOSITORY + " (code)"));

    @Test
    void fixtureEdgesEqualHandWrittenSet() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        assertEquals(EXPECTED_EDGES, FixtureTest.edges(map));
    }

    @Test
    void tableCreatedInLiquibaseAndOnlyPieceTablesBecomeNodes() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        Map<String, CodeMap.Node> tables = map.nodes().stream().filter(n -> n.kind().equals("table"))
                .collect(Collectors.toMap(CodeMap.Node::id, n -> n));
        assertEquals(Set.of(TABLE), tables.keySet());
        // строка 22 changelog: после заголовка лицензии (19 строк), <databaseChangeLog> и <changeSet>
        assertEquals("core/src/main/resources/db/changelog/tenant/0001_initial.xml:22", tables.get(TABLE).attrs().get("created_in"));
    }

    @Test
    void modulesArePathsToSrcIncludingNested() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        Set<String> modules = map.nodes().stream().filter(n -> n.kind().equals("module")).map(CodeMap.Node::id)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of("module:core", "module:ext/ops", "module:loan"), modules);
        CodeMap.Node batch = map.nodes().stream().filter(n -> n.id().equals(BATCH)).findFirst().orElseThrow();
        assertEquals("ext/ops", batch.attrs().get("module"));
        assertFalse(batch.inPiece());
    }

    @Test
    void evidenceIsRelativePathAndLine() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        CodeMap.Edge multiline = map.edges().stream().filter(e -> e.to().equals("module:ext/ops")).findFirst().orElseThrow();
        // заголовок лицензии 18 строк, затем "dependencies {", "implementation(project(path: ':core'))", "implementation(",
        // и на 22-й строке "project(':ext:ops')"
        assertEquals("loan/dependencies.gradle", multiline.path());
        assertEquals(22, multiline.line());
        assertEquals("implementation", multiline.attrs().get("configuration"));
    }

    @Test
    void notBuiltIsDeclaredAndNothingUnparsed() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        String json = map.toJson();
        for (String key : Set.of("method_calls", "runtime_links", "background_jobs", "external_clients", "typed_command_pipeline",
                "sql_from_parts", "spring_mvc", "git_history", "generated_code")) {
            assertTrue(json.contains("\"" + key + "\""), key);
        }
        assertEquals(java.util.List.of(), map.problems());
    }

    @Test
    void twoBuildsGiveIdenticalBytes() throws IOException {
        String first = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT).toJson();
        String second = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT).toJson();
        assertEquals(first, second);
        assertFalse(first.contains(FixtureTest.fixture().toString()), "absolute path leaked into the map");
    }

    @Test
    void oneNodeAndOneEdgePerLine() throws IOException {
        String json = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT).toJson();
        long edgeLines = json.lines().filter(l -> l.contains("\"from\"")).count();
        assertEquals(EXPECTED_EDGES.size(), edgeLines);
    }

    // --- засеянные дефекты --------------------------------------------------------------------------------------

    @Test
    void removingSqlFileRemovesSqlEdges(@TempDir Path tmp) throws IOException {
        Path repo = FixtureTest.copyFixture(tmp);
        Files.delete(repo.resolve("ext/ops/src/main/java/demo/ops/LoanSqlJob.java"));
        Set<String> edges = FixtureTest.edges(MapBuilder.build(repo, PIECE, COMMIT));
        assertTrue(edges.stream().noneMatch(e -> e.startsWith("sql_")), edges.toString());
    }

    @Test
    void addingBuilderCallAddsDispatchEdge(@TempDir Path tmp) throws IOException {
        Path repo = FixtureTest.copyFixture(tmp);
        Files.writeString(repo.resolve("ext/ops/src/main/java/demo/ops/Repayer.java"), """
                package demo.ops;

                import demo.infra.CommandWrapperBuilder;

                public class Repayer {

                    public String run() {
                        return new CommandWrapperBuilder().withJson("{}").repayLoan(1L).build();
                    }
                }
                """, StandardCharsets.UTF_8);
        Set<String> edges = FixtureTest.edges(MapBuilder.build(repo, PIECE, COMMIT));
        assertTrue(edges.contains("dispatches_command class:demo.ops.Repayer -> command:LOAN:REPAY (code)"), edges.toString());
    }

    @Test
    void sameNamedMethodOnOtherObjectGivesNoEdge(@TempDir Path tmp) throws IOException {
        Path repo = FixtureTest.copyFixture(tmp);
        Files.writeString(repo.resolve("ext/ops/src/main/java/demo/ops/NotABuilder.java"), """
                package demo.ops;

                public class NotABuilder {

                    public void run(Scheduler scheduler) {
                        scheduler.repayLoan(2L);
                        new Scheduler().repayLoan(3L);
                    }
                }
                """, StandardCharsets.UTF_8);
        Set<String> edges = FixtureTest.edges(MapBuilder.build(repo, PIECE, COMMIT));
        assertTrue(edges.stream().noneMatch(e -> e.contains("NotABuilder")), edges.toString());
        assertTrue(edges.stream().noneMatch(e -> e.startsWith("dispatches_command " + BATCH + " -> command:LOAN:REPAY")));
    }

    @Test
    void foreignEntityDispatchStaysOutOfMap() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        assertTrue(map.nodes().stream().noneMatch(n -> n.id().startsWith("command:CLIENT")));
    }

    @Test
    void unparsedFileIsReportedAsProblem(@TempDir Path tmp) throws IOException {
        Path repo = FixtureTest.copyFixture(tmp);
        Files.writeString(repo.resolve("loan/src/main/java/demo/loan/Broken.java"), "package demo.loan; class Broken {", StandardCharsets.UTF_8);
        assertEquals(java.util.List.of("unparsed: loan/src/main/java/demo/loan/Broken.java"), MapBuilder.build(repo, PIECE, COMMIT).problems());
    }

    @Test
    void buildDirectoriesAndSystemDirectoryAreSkipped(@TempDir Path tmp) throws IOException {
        Path repo = FixtureTest.copyFixture(tmp);
        Path generated = repo.resolve("loan/build/generated/src/main/java/demo/loan");
        Files.createDirectories(generated);
        Files.writeString(generated.resolve("Generated.java"), "package demo.loan; class Generated {}", StandardCharsets.UTF_8);
        Path system = repo.resolve("monolith-cutter/src/main/java/demo/loan");
        Files.createDirectories(system);
        Files.writeString(system.resolve("Cutter.java"), "package demo.loan; class Cutter {}", StandardCharsets.UTF_8);
        CodeMap map = MapBuilder.build(repo, PIECE, COMMIT);
        assertTrue(map.nodes().stream().noneMatch(n -> n.id().endsWith("Generated") || n.id().endsWith("Cutter")));
    }
}
