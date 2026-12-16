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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * T3.5, рейтинг кандидатов. Карта и история собраны тестом руками, поэтому каждое ожидаемое число посчитано по ним, а не
 * взято из вывода программы.
 *
 * <pre>
 * кусок A: классы a1..a4 (a1 — фоновая задача), REST r1, r2, таблица tA
 * кусок B: классы b1..b3, REST r3, таблица tB
 * кусок C: классы c1..c3
 * кусок D: класс d1 — меньше min_classes 3, не ранжируется
 * depends_on: a1→a2, a2→a3 (внутри A), a3→b1, c1→a1, b1→b2 (внутри B), d1→c2
 * dispatches_command: b2→c3 и c2→b3 — команды в обе стороны, B и C объединяются (merge_min_links 2);
 *   в варианте «в одну сторону» b2→c3 дважды — B клиент C, объединения нет
 * sql_write: a2→tB один раз — меньше порога, но считается в not_in_score у B + C
 * injects: a4→c1 (code) — в балл не входит, в not_in_score у A
 * коммиты окна: 1 {A1} x, 2 {A1, B1} y, 3 {C1} x, 4 {D1} z, 5 {A2} x
 * </pre>
 */
class RankingTest {

    static MapFile map() {
        return map(true);
    }

    static MapFile map(boolean twoWay) {
        Map<String, CodeMap.Node> nodes = new LinkedHashMap<>();
        for (String c : List.of("a1", "a2", "a3", "a4", "b1", "b2", "b3", "c1", "c2", "c3", "d1")) {
            String piece = c.substring(0, 1).toUpperCase();
            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put("piece", piece);
            attrs.put("path", piece + c.substring(1) + ".java");
            if (c.equals("a1")) {
                attrs.put("background_job", "tasklet");
            }
            nodes.put(c, new CodeMap.Node(c, "class", true, true, attrs));
        }
        nodes.put("r1", new CodeMap.Node("r1", "rest_endpoint", true, true, Map.of("piece", "A")));
        nodes.put("r2", new CodeMap.Node("r2", "rest_endpoint", true, true, Map.of("piece", "A")));
        nodes.put("r3", new CodeMap.Node("r3", "rest_endpoint", true, true, Map.of("piece", "B")));
        nodes.put("tA", new CodeMap.Node("tA", "table", true, true, Map.of("piece", "A")));
        nodes.put("tB", new CodeMap.Node("tB", "table", true, true, Map.of("piece", "B")));
        List<CodeMap.Edge> edges = new ArrayList<>();
        for (String[] e : new String[][] { { "a1", "a2" }, { "a2", "a3" }, { "a3", "b1" }, { "c1", "a1" }, { "b1", "b2" }, { "d1", "c2" } }) {
            edges.add(edge(e[0], e[1], "depends_on", CodeMap.Origin.CODE));
        }
        edges.add(edge("b2", "c3", "dispatches_command", CodeMap.Origin.CODE));
        edges.add(twoWay ? edge("c2", "b3", "dispatches_command", CodeMap.Origin.CODE) : edge("b2", "c3", "dispatches_command", CodeMap.Origin.CODE));
        edges.add(edge("a2", "tB", "sql_write", CodeMap.Origin.SUSPECTED));
        edges.add(edge("a4", "c1", "injects", CodeMap.Origin.CODE));
        return new MapFile("*", "abc", nodes, edges);
    }

    private static CodeMap.Edge edge(String from, String to, String kind, CodeMap.Origin origin) {
        return new CodeMap.Edge(from, to, kind, origin, "x.java", 1, Map.of());
    }

    static GitHistory.Window window() {
        return new GitHistory.Window(0, 10,
                List.of(new GitHistory.Commit("1", 1, "x", List.of("A1.java")), new GitHistory.Commit("2", 2, "y", List.of("A1.java", "B1.java")),
                        new GitHistory.Commit("3", 3, "x", List.of("C1.java")), new GitHistory.Commit("4", 4, "z", List.of("D1.java")),
                        new GitHistory.Commit("5", 5, "x", List.of("A2.java"))));
    }

    static CutterConfig config(int mergeMinLinks) throws IOException {
        CutterConfig base = WholeMapTest.config();
        ObjectNode raw = base.raw().deepCopy();
        ((ObjectNode) raw.path("rating")).put("merge_min_links", mergeMinLinks);
        return new CutterConfig(base.rootPackage(), base.pieceDepth(), base.excludeModules(), base.hiddenPackages(), base.approvedBoundaries(),
                raw);
    }

    static JsonNode rating(int mergeMinLinks) throws IOException {
        return new ObjectMapper().readTree(Ranking.toJson(Ranking.rate(map(), window(), config(mergeMinLinks))));
    }

    @Test
    void scoresAreCountedByHand() throws IOException {
        JsonNode r = rating(2);
        JsonNode c = r.path("candidates");
        assertEquals(2, c.size());
        // A: нагрузка 2 + 1 + 1 = 4 из 4 → 0,4; коммиты 1, 2, 5 = 3 из 3 → 0,3; внутри 2, внутрь 1, наружу 1 → 1 - 2/4 = 0,5 → 0,15
        assertEquals("A", c.get(0).path("candidate").asText());
        assertEquals(0.85, c.get(0).path("score").asDouble(), 1e-9);
        assertEquals(2, c.get(0).path("numbers").path("change_frequency").path("value").path("authors").asInt());
        assertEquals("{\"B\":1,\"C\":1}", c.get(0).path("numbers").path("separability").path("inputs").path("neighbors").toString());
        assertEquals(1, c.get(0).path("numbers").path("not_in_score").path("value").path("injects_across_code").asInt());
        // B + C: нагрузка 1 + 1 + 0 = 2 из 4 → 0,2; коммиты 2, 3 = 2 из 3 → 0,3 × 0,6667 = 0,2;
        // внутри 1 (b1→b2), внутрь 2 (a3→b1, d1→c2), наружу 1 (c1→a1) → 1 - 3/4 = 0,25 → 0,075
        assertEquals("B + C", c.get(1).path("candidate").asText());
        assertEquals(0.475, c.get(1).path("score").asDouble(), 1e-9);
        assertEquals(6, c.get(1).path("classes").asInt());
        assertEquals(1, c.get(1).path("numbers").path("not_in_score").path("value").path("table_writes_from_outside_suspected").asInt());
        assertEquals("[{\"candidate\":\"D\",\"classes\":1}]", r.path("not_ranked").toString());
        assertEquals("[{\"pieces\":[\"B\",\"C\"],\"table_writes\":0,\"commands_a_to_b\":1,\"commands_b_to_a\":1,\"total\":2}]", r.path("merges").toString());
        // разброс: (0,85 - 0,475) / 0,85 = 0,4412
        assertEquals(0.4412, r.path("spread").path("relative_gap").asDouble(), 1e-9);
        assertFalse(r.path("spread").path("flat").asBoolean());
    }

    @Test
    void seededDefectHigherMergeThresholdSplitsCandidates() throws IOException {
        // порог 3: B и C отдельно; C — 3 класса, нагрузки нет, коммит 3 → 1/3; внутри 0, внутрь 1, наружу 1 → 0
        JsonNode c = rating(3).path("candidates");
        assertEquals(3, c.size());
        assertEquals("C", c.get(2).path("candidate").asText());
        assertEquals(0.1, c.get(2).path("score").asDouble(), 1e-9);
    }

    @Test
    void oneWayCommandsAreClientNotMerge() throws IOException {
        // B шлёт C две команды, C в B — ни одной: объединения нет, у B client_of {C: 2}
        JsonNode r = new ObjectMapper().readTree(Ranking.toJson(Ranking.rate(map(false), window(), config(2))));
        assertEquals(0, r.path("merges").size());
        JsonNode c = r.path("candidates");
        assertEquals(3, c.size());
        assertEquals("B", c.get(1).path("candidate").asText());
        // B: нагрузка 2 из 4 → 0,2; коммит 2 = 1 из 3 → 0,1; внутри 1, внутрь 1 (a3→b1), наружу 0 → 0,5 → 0,15
        assertEquals(0.45, c.get(1).path("score").asDouble(), 1e-9);
        assertEquals("{\"C\":2}", c.get(1).path("numbers").path("not_in_score").path("client_of").toString());
    }

    @Test
    void sameInputSameBytes() throws IOException {
        assertEquals(Ranking.toJson(Ranking.rate(map(), window(), config(2))), Ranking.toJson(Ranking.rate(map(), window(), config(2))));
    }
}
