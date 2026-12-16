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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** T3.7a: числа в {@code rating.md} и {@code pieces.md} совпадают с {@code rating.json}. */
class ViewsTest {

    private static final Pattern TOP_ROW = Pattern.compile(
            "^\\| (\\d+) \\| `([^`]+)` \\| `[█░]{10}` ([0-9.]+) \\| `[█░]{10}` (\\d+) \\| `[█░]{10}` (\\d+) \\| `[█░]{10}` ([0-9.]+) \\| .+ \\|$");

    @Test
    void barIsProportional() {
        assertEquals("██████████", Views.bar(4, 4));
        assertEquals("█████░░░░░", Views.bar(2, 4));
        assertEquals("░░░░░░░░░░", Views.bar(0, 4));
    }

    @Test
    void ratingMarkdownNumbersEqualJson() throws IOException {
        JsonNode rating = RankingTest.rating(2);
        String md = Views.ratingMarkdown(rating);
        assertHeader(md);
        List<String[]> rows = new ArrayList<>();
        for (String line : md.split("\n")) {
            Matcher m = TOP_ROW.matcher(line);
            if (m.matches()) {
                rows.add(new String[] { m.group(1), m.group(2), m.group(3), m.group(4), m.group(5), m.group(6) });
            }
        }
        JsonNode candidates = rating.path("candidates");
        assertEquals(candidates.size(), rows.size());
        // в md два знака после запятой: допуск — половина последнего знака
        for (int i = 0; i < rows.size(); i++) {
            JsonNode c = candidates.get(i);
            JsonNode n = c.path("numbers");
            String[] row = rows.get(i);
            assertEquals(c.path("rank").asText(), row[0]);
            assertEquals(c.path("candidate").asText(), row[1]);
            assertEquals(c.path("score").asDouble(), Double.parseDouble(row[2]), 0.00501);
            assertEquals(n.path("load").path("value").path("total").asText(), row[3]);
            assertEquals(n.path("change_frequency").path("value").path("commits").asText(), row[4]);
            assertEquals(n.path("separability").path("value").path("separability").asDouble(), Double.parseDouble(row[5]), 0.00501);
        }
        // первая строка — 0,85 при максимуме 0,85: полная полоска; вторая — 0,475: 0,559 → 6 клеток
        assertTrue(md.contains("| 1 | `A` | `██████████` 0.85 |"), md);
        assertTrue(md.contains("| 2 | `B + C` | `██████░░░░` 0.48 |"), md);
        assertTrue(md.contains("| `B` + `C` | 0 | 1 | 1 | 2 |"), md);
        assertTrue(md.contains("`D` (1)"), md);
    }

    @Test
    void clientOfIsShownInBreakdown() throws IOException {
        JsonNode rating = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(Ranking.toJson(Ranking.rate(RankingTest.map(false), RankingTest.window(), RankingTest.config(2))));
        String md = Views.ratingMarkdown(rating);
        // B шлёт C две команды (см. RankingTest)
        assertTrue(md.contains("Клиент других кусков (отправляет им команды): `C` 2."), md);
        assertTrue(md.contains("Таких пар нет."), md);
    }

    @Test
    void piecesMarkdownEdgesAreCandidatePairs() throws IOException {
        JsonNode rating = RankingTest.rating(2);
        String md = Views.piecesMarkdown(rating);
        assertHeader(md);
        assertTrue(md.contains("```mermaid\ngraph LR\n"), md);
        List<String> listed = new ArrayList<>();
        for (String line : md.split("\n")) {
            if (line.startsWith("- `")) {
                listed.add(line);
            }
        }
        // у A соседи B (a3→b1) и C (c1→a1) входят в кандидата «B + C» — по стрелке в каждую сторону;
        // у «B + C» соседи A (пара уже нарисована) и D (d1→c2)
        List<String> expected = List.of("- `A` → `B + C`: 1", "- `B + C` → `A`: 1", "- `D` → `B + C`: 1");
        assertEquals(expected, listed);
        long arrows = md.lines().filter(l -> l.contains(" --> ")).count();
        assertEquals(expected.size(), arrows);
    }

    private static void assertHeader(String md) {
        String[] lines = md.split("\n");
        assertTrue(lines[2].startsWith("> **Что это:**"), lines[2]);
        assertTrue(lines[4].startsWith("> **Коммит монолита:** `abc`"), lines[4]);
        assertTrue(lines[6].startsWith("> **Не учтено:**"), lines[6]);
    }

    @Test
    void sharedPieceGoesToTableNotDiagram() throws IOException {
        // четыре кандидата, от core зависят K1–K3 — ровно порог общего куска max(3, половина от 4) = 3; от side — только K1
        com.fasterxml.jackson.databind.node.ObjectNode rating = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        rating.put("commit", "abc");
        com.fasterxml.jackson.databind.node.ArrayNode list = rating.putArray("candidates");
        for (int i = 1; i <= 4; i++) {
            com.fasterxml.jackson.databind.node.ObjectNode c = list.addObject();
            c.put("rank", i).put("candidate", "K" + i).put("score", 1.0 / i);
            c.putArray("pieces").add("K" + i);
            com.fasterxml.jackson.databind.node.ObjectNode nb = c.putObject("numbers").putObject("separability").putObject("inputs").putObject("neighbors");
            if (i < 4) {
                nb.put("core", 10 * i);
            }
            if (i == 1) {
                nb.put("side", 5);
                ((com.fasterxml.jackson.databind.node.ObjectNode) c.path("numbers").path("separability").path("inputs")).putObject("neighbors_out").put("side", 5);
            }
        }
        String md = Views.piecesMarkdown(rating);
        assertTrue(md.contains("| `core` | `K1` 10, `K2` 20, `K3` 30 |"), md);
        assertEquals(List.of("- `K1` → `side`: 5"), md.lines().filter(l -> l.startsWith("- `")).toList());
        assertTrue(md.lines().noneMatch(l -> l.contains("[\"core\"]")), md);
    }
}
