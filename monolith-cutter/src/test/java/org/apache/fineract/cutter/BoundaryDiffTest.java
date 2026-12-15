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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Черновик границы и отчёт о новых связях через неё: четыре случая брифа среза 2 на учебном монолите. */
class BoundaryDiffTest {

    private static final Boundary BOUNDARY = new Boundary("draft", "demo.loan", Set.of("m_demo_loan"), Set.of("LOAN"));

    private static MapFile fixtureMap(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("map.json");
        Files.writeString(file, MapBuilder.build(FixtureTest.fixture(), FixtureTest.PIECE, FixtureTest.COMMIT).toJson());
        return MapFile.read(file);
    }

    private static MapFile with(MapFile map, CodeMap.Edge extra) {
        List<CodeMap.Edge> edges = new ArrayList<>(map.edges());
        edges.add(extra);
        return new MapFile(map.piece(), "head", new TreeMap<>(map.nodes()), edges);
    }

    private static CodeMap.Edge dependsOn(String from, String to, int line) {
        return new CodeMap.Edge("class:" + from, "class:" + to, "depends_on", CodeMap.Origin.CODE, "x/X.java", line, Map.of());
    }

    @Test
    void sameMapsGiveNothing(@TempDir Path dir) throws IOException {
        MapFile map = fixtureMap(dir);
        assertEquals(List.of(), BoundaryDiff.newCrossings(map, map, BOUNDARY));
    }

    @Test
    void newCrossingInHeadIsReported(@TempDir Path dir) throws IOException {
        MapFile base = fixtureMap(dir);
        CodeMap.Edge added = dependsOn("demo.ops.Scheduler", "demo.loan.domain.Loan", 7);
        MapFile head = with(base, added);
        assertEquals(List.of(added), BoundaryDiff.newCrossings(base, head, BOUNDARY));
        String report = BoundaryDiff.report(base, head, BOUNDARY);
        assertTrue(report.contains("| depends_on (code) | внутрь | `class:demo.ops.Scheduler` | `class:demo.loan.domain.Loan` | `x/X.java:7` |"),
                report);
        assertTrue(report.contains("Решение 0002"), report);
        assertTrue(report.contains("ничего не блокирует"), report);
    }

    @Test
    void newEdgeInsideThePieceGivesNothing(@TempDir Path dir) throws IOException {
        MapFile base = fixtureMap(dir);
        MapFile head = with(base, dependsOn("demo.loan.api.LoanResource", "demo.loan.domain.Loan", 3));
        assertEquals(List.of(), BoundaryDiff.newCrossings(base, head, BOUNDARY));
    }

    @Test
    void crossingAlreadyInBaseGivesNothingEvenIfItMoved(@TempDir Path dir) throws IOException {
        MapFile base = fixtureMap(dir);
        // CreateLoanHandler -> LoanRepository есть в базе; в кандидате та же связь на другой строке
        CodeMap.Edge old = base.edges().stream().filter(e -> e.from().equals("class:demo.ops.CreateLoanHandler") && e.kind().equals("depends_on"))
                .findFirst().orElseThrow();
        List<CodeMap.Edge> moved = new ArrayList<>(base.edges());
        moved.remove(old);
        moved.add(new CodeMap.Edge(old.from(), old.to(), old.kind(), old.origin(), old.path(), old.line() + 40, old.attrs()));
        MapFile head = new MapFile(base.piece(), "head", base.nodes(), moved);
        assertTrue(BOUNDARY.crosses(old));
        assertEquals(List.of(), BoundaryDiff.newCrossings(base, head, BOUNDARY));
    }

    @Test
    void crossingsByKindOnFixture(@TempDir Path dir) throws IOException {
        // руками по EXPECTED_EDGES MapBuilderTest: снаружи внутрь — CreateLoanHandler -> LoanRepository, LoanSqlJob пишет и читает
        // m_demo_loan, LoanBatch -> LOAN:CREATE; изнутри наружу — две depends_on и LOAN:CREATE -> CreateLoanHandler.
        // Связи модулей граница не судит.
        assertEquals(Map.of("depends_on, внутрь", 1, "depends_on, наружу", 2, "sql_write, внутрь", 1, "sql_read, внутрь", 1,
                "dispatches_command, внутрь", 1, "handled_by, наружу", 1), BoundaryDiff.crossingsByKind(fixtureMap(dir), BOUNDARY));
    }

    @Test
    void boundaryMismatchWithMapIsListed(@TempDir Path dir) throws IOException {
        Boundary wrong = new Boundary("draft", "demo.loan", Set.of("m_demo_client"), Set.of("LOAN"));
        assertEquals(List.of("table in map, not in boundary: m_demo_loan", "table in boundary, not in map: m_demo_client"),
                wrong.mismatches(fixtureMap(dir)));
        assertEquals(List.of(), BOUNDARY.mismatches(fixtureMap(dir)));
    }

    @Test
    void loanaccountDraftParses() throws IOException {
        Boundary draft = Boundary.read(Path.of("docs/decisions/boundaries/loanaccount.yaml"));
        assertEquals("draft", draft.status());
        assertEquals("org.apache.fineract.portfolio.loanaccount", draft.piece());
        assertTrue(draft.tables().contains("m_loan"));
        assertTrue(draft.commandEntities().contains("LOAN"));
    }

    @Test
    void boundaryWithoutStatusIsRejected(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("b.yaml");
        Files.writeString(file, "piece: demo.loan\ntables: []\ncommand_entities: []\n");
        assertThrows(IOException.class, () -> Boundary.read(file));
        Files.writeString(file, "status: approved-by-me\npiece: demo.loan\ntables: []\ncommand_entities: []\n");
        assertThrows(IOException.class, () -> Boundary.read(file));
    }
}
