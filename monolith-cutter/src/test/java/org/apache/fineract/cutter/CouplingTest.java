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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Срез 6: связность куска до/после и «что если» на маленькой карте, собранной в тесте. Все ожидания выписаны руками по
 * списку связей ниже.
 */
class CouplingTest {

    private static final Boundary BOUNDARY = new Boundary("draft", "demo.loan", Set.of("m_loan"), Set.of("LOAN"));
    private static final Set<String> API = Set.of("demo.loan.api");

    private static CodeMap.Edge edge(String from, String to, String kind, Map<String, String> attrs) {
        return new CodeMap.Edge(from, to, kind, CodeMap.Origin.CODE, "x/X.java", 1, attrs);
    }

    private static CodeMap.Edge edge(String from, String to, String kind) {
        return edge(from, to, kind, Map.of());
    }

    /**
     * Карта «до»: шесть связей через границу, которые судит правило (1–6), и три, которые не считаются (7–9).
     */
    private static List<CodeMap.Edge> beforeEdges() {
        List<CodeMap.Edge> e = new ArrayList<>();
        e.add(edge("class:demo.client.Client", "class:demo.loan.domain.Loan", "depends_on")); // 1 внутрь, client
        e.add(edge("class:demo.client.ClientService", "class:demo.loan.service.LoanService", "injects")); // 2 внутрь, client
        e.add(edge("class:demo.ops.Job", "table:m_loan", "sql_write")); // 3 внутрь, ops, чужая запись
        e.add(edge("class:demo.ops.Report", "table:m_loan", "sql_read")); // 4 внутрь, ops, чтение таблицы
        e.add(edge("class:demo.loan.domain.Loan", "class:demo.client.Client", "depends_on")); // 5 наружу, client
        e.add(edge("class:demo.ops.Job", "class:demo.loan.api.LoanApi", "depends_on")); // 6 внутрь, в интерфейс
        e.add(edge("class:demo.client.Client", "class:demo.loan.domain.Loan", "duplicates")); // 7 не судится
        e.add(edge("class:demo.ops.Job", "table:m_loan", "accesses_table", Map.of("access", "read"))); // 8 не запись
        e.add(edge("class:demo.client.X", "class:demo.ops.Y", "depends_on")); // 9 не через границу
        return e;
    }

    private static MapFile map(String commit, List<CodeMap.Edge> edges) {
        return new MapFile("*", commit, new TreeMap<>(), edges);
    }

    /** «После»: убраны связи 2 (injects) и 3 (sql_write), добавлена injects из ops в интерфейс. */
    private static MapFile after() {
        List<CodeMap.Edge> e = new ArrayList<>(beforeEdges());
        e.remove(2);
        e.remove(1);
        e.add(edge("class:demo.ops.Job", "class:demo.loan.api.LoanApi", "injects"));
        return map("after", e);
    }

    private static CutterConfig config(Path dir) throws IOException {
        Path file = dir.resolve("cutter.yaml");
        Files.writeString(file, "root_package: demo\npiece_depth: 1\nlayer_packages: []\nexclude_modules: []\nhidden_packages: []\n");
        return CutterConfig.read(file);
    }

    @Test
    void beforeAfterCountsByHand(@TempDir Path dir) throws IOException {
        JsonNode r = Coupling.beforeAfter(map("before", beforeEdges()), after(), BOUNDARY, API, config(dir));
        JsonNode b = r.path("before");
        assertEquals(6, b.path("links").asInt());
        assertEquals(5, b.path("inward").asInt());
        assertEquals(1, b.path("outward").asInt());
        assertEquals(2, b.path("neighbors_count").asInt());
        assertEquals(1, b.path("foreign_writes").asInt());
        assertEquals(1, b.path("tables_read_by_others").asInt());
        assertEquals(1, b.path("by_kind").path("injects").path("in").asInt());
        assertEquals(2, b.path("by_neighbor").path("client").path("in").asInt());
        assertEquals(1, b.path("by_neighbor").path("client").path("out").asInt());
        assertEquals(3, b.path("by_neighbor").path("ops").path("in").asInt());
        JsonNode a = r.path("after");
        assertEquals(5, a.path("links").asInt());
        assertEquals(0, a.path("foreign_writes").asInt());
        assertEquals(2, r.path("disappeared").size());
        assertEquals(1, r.path("appeared").size());
        assertEquals("class:demo.ops.Job", r.path("appeared").get(0).path("from").asText());
        // осталось разорвать: связи 1 и 4 (внутрь, не в интерфейс)
        assertEquals(2, r.path("to_break_count").asInt());
    }

    @Test
    void whatIfKeepsLinksIntoInterface(@TempDir Path dir) throws IOException {
        JsonNode r = Coupling.whatIf(map("m", beforeEdges()), BOUNDARY, API, config(dir));
        assertEquals(6, r.path("before").path("links").asInt());
        // остаются связь наружу (5) и связь в интерфейс (6)
        assertEquals(2, r.path("after").path("links").asInt());
        assertEquals(4, r.path("to_break_count").asInt());
        r.path("to_break").forEach(l -> assertFalse(l.path("to").asText().startsWith("class:demo.loan.api."), l.toString()));
    }

    @Test
    void interfacePackagesFromBoundaryFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("loan.yaml");
        Files.writeString(file, "status: draft\npiece: demo.loan\ntables: [m_loan]\ncommand_entities: [LOAN]\ninterface_packages: [api, service]\n");
        Set<String> iface = Coupling.interfacePackages(file, "demo.loan");
        assertEquals(Set.of("demo.loan.api", "demo.loan.service"), iface);
        assertEquals(Set.of("demo.loan.api"), Coupling.interfacePackages(null, "demo.loan"));
        JsonNode r = Coupling.whatIf(map("m", beforeEdges()), BOUNDARY, iface, config(dir));
        // связь 2 теперь в интерфейс: разорвать 1, 3, 4
        assertEquals(3, r.path("to_break_count").asInt());
    }

    @Test
    void markdownNumbersEqualJson(@TempDir Path dir) throws IOException {
        JsonNode r = new ObjectMapper()
                .readTree(Coupling.toJson(Coupling.beforeAfter(map("before", beforeEdges()), after(), BOUNDARY, API, config(dir))));
        String md = CouplingView.markdown(r);
        assertTrue(md.contains("Было 6 связей с 2 соседями, стало 5. Осталось разорвать: 2"), md);
        for (String[] m : CouplingView.METRICS) {
            Matcher row = Pattern.compile("\\| " + Pattern.quote(m[1]) + " \\| `[█░]+` (\\d+) \\| `[█░]+` (\\d+) \\| ([+-]?\\d+) \\|").matcher(md);
            assertTrue(row.find(), m[1] + "\n" + md);
            int was = r.path("before").path(m[0]).asInt();
            int now = r.path("after").path(m[0]).asInt();
            assertEquals(was, Integer.parseInt(row.group(1)), m[1]);
            assertEquals(now, Integer.parseInt(row.group(2)), m[1]);
            assertEquals(now - was, Integer.parseInt(row.group(3)), m[1]);
        }
        assertEquals(2, md.split("```mermaid", -1).length - 1, md);
    }

    @Test
    void vanishedArrowDashedNewArrowRed(@TempDir Path dir) throws IOException {
        // после: все связи client внутрь (1, 2) исчезли, появился новый сосед fees
        List<CodeMap.Edge> e = new ArrayList<>(beforeEdges());
        e.remove(1);
        e.remove(0);
        e.add(edge("class:demo.fees.Fee", "class:demo.loan.domain.Loan", "depends_on"));
        String md = CouplingView.markdown(Coupling.beforeAfter(map("before", beforeEdges()), map("after", e), BOUNDARY, API, config(dir)));
        String before = md.substring(md.indexOf("## До"), md.indexOf("## После"));
        String after = md.substring(md.indexOf("## После"), md.indexOf("## Метрики"));
        assertTrue(before.contains("-.->|2| p"), before);
        assertFalse(before.contains("stroke:red"), before);
        assertTrue(after.contains("stroke:red"), after);
        assertFalse(after.contains("-.->"), after);
    }

    @Test
    void atMostTwelveNodesAndSharedNotDrawn(@TempDir Path dir) throws IOException {
        List<CodeMap.Edge> e = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            e.add(edge("class:demo.p" + i + ".A", "class:demo.loan.domain.Loan", "depends_on"));
            // все 15 кусков зависят от core: он общий
            e.add(edge("class:demo.p" + i + ".A", "class:demo.core.Base", "depends_on"));
        }
        e.add(edge("class:demo.loan.domain.Loan", "class:demo.core.Base", "depends_on"));
        JsonNode r = Coupling.whatIf(map("m", e), BOUNDARY, API, config(dir));
        assertEquals(List.of("core"), List.of(r.path("shared_pieces").get(0).asText()));
        String md = CouplingView.markdown(r);
        for (String diagram : md.split("```mermaid").length > 1 ? List.of(md.split("```mermaid")[1], md.split("```mermaid")[2]) : List.<String>of()) {
            String body = diagram.substring(0, diagram.indexOf("```"));
            Matcher node = Pattern.compile("\\b(p|n\\d+|nx)[\\[(]").matcher(body);
            int nodes = 0;
            while (node.find()) {
                nodes++;
            }
            assertTrue(nodes <= 12, "nodes: " + nodes + "\n" + body);
            assertFalse(body.contains("\"core\""), body);
        }
        assertTrue(md.contains("Общие куски (на схеме не нарисованы, связи в обе стороны): core"), md);
    }
}
