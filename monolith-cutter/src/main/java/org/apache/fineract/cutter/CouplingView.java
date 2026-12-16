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

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * {@code coupling.md}: функция над {@code coupling.json} без новых вычислений. Каждое число на странице взято из JSON.
 * На схеме — кусок и до {@value #NEIGHBORS} соседей, остальные собраны в узел «прочие»: не больше {@value #MAX_NODES}
 * узлов. Общие куски не рисуются, а перечислены под схемой.
 */
public final class CouplingView {

    static final int NEIGHBORS = 10;
    static final int MAX_NODES = 12;
    static final int MAX_ROWS = 30;
    private static final int BAR = 10;

    private CouplingView() {}

    static final String[][] METRICS = { { "links", "Связей через границу" }, { "inward", "Внутрь куска" }, { "outward", "Наружу из куска" },
            { "neighbors_count", "Соседей" }, { "foreign_writes", "Чужие записи в таблицы куска" },
            { "tables_read_by_others", "Таблицы куска, которые читает чужой код" }, { "commands_across", "Команды через границу" } };

    public static String markdown(JsonNode r) {
        JsonNode before = r.path("before");
        JsonNode after = r.path("after");
        boolean whatIf = r.path("mode").asText().equals("what_if");
        StringBuilder md = new StringBuilder("# Связность куска `").append(r.path("piece").asText()).append("`\n\n");
        md.append("Что это: связи куска с остальным монолитом ").append(whatIf ? "сейчас и в целевом состоянии «что если» (внутрь — только через интерфейс "
                + String.join(", ", strings(r.path("interface_packages"))) + ")" : "до и после изменения").append(".  \n");
        md.append("Коммиты: до `").append(r.path("before_commit").asText()).append("`, после `").append(r.path("after_commit").asText())
                .append(whatIf ? "` (та же карта)" : "`").append(".  \n");
        md.append("Не учтено: связи, которых нет в карте (вызовы методов, сгенерированный код, SQL из частей строки), дубли и история; "
                + "отделимость из рейтинга не пересчитана; в режиме «что если» связи наружу остаются как есть.\n\n");
        md.append(sentence(r)).append("\n\n");
        Set<String> shared = new TreeSet<>(strings(r.path("shared_pieces")));
        List<String> drawn = drawnNeighbors(before.path("by_neighbor"), after.path("by_neighbor"), shared);
        md.append("## До\n\n").append(diagram(r, before.path("by_neighbor"), after.path("by_neighbor"), drawn, shared, true));
        md.append("## После\n\n").append(diagram(r, after.path("by_neighbor"), before.path("by_neighbor"), drawn, shared, false));
        md.append("Стрелка — направление связи, число — сколько связей. Пунктир на схеме «до» — связи с этим соседом в эту сторону исчезнут; "
                + "красная стрелка на схеме «после» — новые.\n\n");
        md.append(sharedLine(before.path("by_neighbor"), after.path("by_neighbor"), shared)).append("\n\n");
        md.append("## Метрики\n\n| Метрика | Было | Стало | Разница |\n|---|---|---|---|\n");
        for (String[] m : METRICS) {
            row(md, m[1], before.path(m[0]).asInt(), after.path(m[0]).asInt());
        }
        Set<String> kinds = new TreeSet<>(Coupling.keys(before.path("by_kind")));
        kinds.addAll(Coupling.keys(after.path("by_kind")));
        for (String kind : kinds) {
            row(md, "вид `" + kind + "`", total(before.path("by_kind").path(kind)), total(after.path("by_kind").path(kind)));
        }
        md.append("\n## Что разорвать\n\n");
        JsonNode toBreak = r.path("to_break");
        md.append("Всего: ").append(r.path("to_break_count").asInt()).append(toBreak.size() > MAX_ROWS ? "; здесь первые " + MAX_ROWS
                + ", остальные — в `coupling.json`" : "").append(".\n\n");
        if (!toBreak.isEmpty()) {
            md.append("| Сосед | Вид | Откуда | Куда | Где в коде |\n|---|---|---|---|---|\n");
            for (int i = 0; i < Math.min(MAX_ROWS, toBreak.size()); i++) {
                JsonNode l = toBreak.get(i);
                md.append("| ").append(l.path("neighbor").asText()).append(" | ").append(l.path("kind").asText()).append(" | `")
                        .append(l.path("from").asText()).append("` | `").append(l.path("to").asText()).append("` | `").append(l.path("at").asText())
                        .append("` |\n");
            }
        }
        md.append("\n> ").append(BoundaryDiff.LIMITS).append('\n');
        return md.toString();
    }

    /** Одна фраза без терминов: было, стало, что осталось разорвать и с кем больше всего. */
    static String sentence(JsonNode r) {
        Map<String, Integer> per = new LinkedHashMap<>();
        r.path("to_break").forEach(l -> per.merge(l.path("neighbor").asText(), 1, Integer::sum));
        List<Map.Entry<String, Integer>> top = new ArrayList<>(per.entrySet());
        top.sort(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        StringBuilder s = new StringBuilder("Было ").append(r.path("before").path("links").asInt()).append(" связей с ")
                .append(r.path("before").path("neighbors_count").asInt()).append(" соседями, стало ").append(r.path("after").path("links").asInt())
                .append(". Осталось разорвать: ").append(r.path("to_break_count").asInt());
        if (!top.isEmpty()) {
            s.append(" (больше всего — ");
            List<String> parts = new ArrayList<>();
            top.stream().limit(3).forEach(e -> parts.add(e.getKey() + ": " + e.getValue()));
            s.append(String.join(", ", parts)).append(')');
        }
        return s.append('.').toString();
    }

    private static List<String> drawnNeighbors(JsonNode before, JsonNode after, Set<String> shared) {
        Map<String, Integer> weight = new LinkedHashMap<>();
        for (JsonNode side : List.of(before, after)) {
            for (String n : Coupling.keys(side)) {
                if (!shared.contains(n)) {
                    weight.merge(n, total(side.path(n)), Integer::sum);
                }
            }
        }
        List<Map.Entry<String, Integer>> list = new ArrayList<>(weight.entrySet());
        list.sort(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        return list.stream().limit(NEIGHBORS).map(Map.Entry::getKey).toList();
    }

    /** Схема одного состояния; {@code other} — другое состояние, чтобы пометить исчезающие (до) и новые (после) стрелки. */
    private static String diagram(JsonNode r, JsonNode mine, JsonNode other, List<String> drawn, Set<String> shared, boolean isBefore) {
        StringBuilder g = new StringBuilder("```mermaid\ngraph LR\n");
        g.append("  p((\"").append(r.path("piece").asText()).append("\"))\n");
        List<String> styles = new ArrayList<>();
        int[] index = { 0 };
        Map<String, int[]> groups = new LinkedHashMap<>();
        for (int i = 0; i < drawn.size(); i++) {
            groups.put("n" + i + "[\"" + drawn.get(i) + "\"]", new int[] { mine.path(drawn.get(i)).path("in").asInt(),
                    mine.path(drawn.get(i)).path("out").asInt(), other.path(drawn.get(i)).path("in").asInt(), other.path(drawn.get(i)).path("out").asInt() });
        }
        int[] rest = new int[4];
        int restCount = 0;
        for (String n : Coupling.keys(mine)) {
            if (!drawn.contains(n) && !shared.contains(n)) {
                restCount++;
                rest[0] += mine.path(n).path("in").asInt();
                rest[1] += mine.path(n).path("out").asInt();
                rest[2] += other.path(n).path("in").asInt();
                rest[3] += other.path(n).path("out").asInt();
            }
        }
        if (restCount > 0) {
            groups.put("nx[\"прочие: " + restCount + "\"]", rest);
        }
        for (Map.Entry<String, int[]> e : groups.entrySet()) {
            String node = e.getKey();
            int[] c = e.getValue();
            arrow(g, styles, index, node, "p", c[0], c[2], isBefore);
            arrow(g, styles, index, "p", node, c[1], c[3], isBefore);
        }
        styles.forEach(s -> g.append("  ").append(s).append('\n'));
        return g.append("```\n\n").toString();
    }

    private static void arrow(StringBuilder g, List<String> styles, int[] index, String from, String to, int count, int otherCount,
            boolean isBefore) {
        if (count == 0) {
            return;
        }
        boolean gone = isBefore && otherCount == 0;
        boolean fresh = !isBefore && otherCount == 0;
        g.append("  ").append(from).append(gone ? " -.->|" : " -->|").append(count).append("| ").append(to).append('\n');
        int width = count >= 100 ? 5 : count >= 30 ? 4 : count >= 10 ? 3 : count >= 3 ? 2 : 1;
        styles.add("linkStyle " + index[0] + " stroke-width:" + width + "px" + (fresh ? ",stroke:red" : ""));
        index[0]++;
    }

    private static String sharedLine(JsonNode before, JsonNode after, Set<String> shared) {
        if (shared.isEmpty()) {
            return "Общих кусков нет.";
        }
        List<String> parts = new ArrayList<>();
        for (String s : shared) {
            parts.add(s + " — было " + total(before.path(s)) + ", стало " + total(after.path(s)));
        }
        return "Общие куски (на схеме не нарисованы, связи в обе стороны): " + String.join("; ", parts) + ".";
    }

    /** Строка метрики; полоски в масштабе большего из двух чисел строки. */
    private static void row(StringBuilder md, String name, int was, int now) {
        int max = Math.max(was, now);
        int diff = now - was;
        md.append("| ").append(name).append(" | `").append(bar(was, max)).append("` ").append(was).append(" | `").append(bar(now, max))
                .append("` ").append(now).append(" | ").append(diff > 0 ? "+" + diff : String.valueOf(diff)).append(" |\n");
    }

    static String bar(int value, int max) {
        int filled = max <= 0 ? 0 : (int) Math.round(BAR * (double) value / max);
        return "█".repeat(filled) + "░".repeat(BAR - filled);
    }

    private static int total(JsonNode inOut) {
        return inOut.path("in").asInt() + inOut.path("out").asInt();
    }

    private static List<String> strings(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(n -> result.add(n.asText()));
        return result;
    }
}
