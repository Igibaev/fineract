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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Человекочитаемый вид рейтинга (срез 3, T3.7a): {@code rating.md} и {@code pieces.md}. Это функция над
 * {@code rating.json} без новых вычислений: каждое число на странице взято из файла рейтинга.
 */
public final class Views {

    static final int TOP = 10;
    static final int MAX_NODES = 25;
    static final int NEIGHBORS_PER_CANDIDATE = 3;
    static final int SHARED_MIN = 3;
    private static final int BAR = 10;
    /** Подписи чисел {@code not_in_score} для человека; источник связи — в скобках. */
    private static final Map<String, String> EXTRA = Map.of("table_writes_from_outside_code", "чужих записей в таблицы (code)",
            "table_writes_from_outside_suspected", "чужих записей в таблицы (suspected)", "commands_across_code",
            "команд через границу (code)", "changes_with_across_history", "совместных изменений с соседями (history)",
            "duplicates_across_code", "дублей кода с соседями (code)", "dynamic_lookups_suspected", "поисков класса по имени (suspected)", "injects_across_code",
            "внедрений реализации через границу (code)", "injects_across_suspected", "внедрений, где реализаций несколько (suspected)");

    private Views() {}

    /** Полоска из символов: доля {@code value / max}, 10 клеток. */
    static String bar(double value, double max) {
        int filled = max <= 0 ? 0 : (int) Math.round(Math.min(1.0, value / max) * BAR);
        return "█".repeat(filled) + "░".repeat(BAR - filled);
    }

    static String number(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String header(JsonNode rating, String what) {
        return "> **Что это:** " + what + "\n>\n> **Коммит монолита:** `" + rating.path("commit").asText() + "`\n>\n"
                + "> **Не учтено:** реальная нагрузка (метрик нет — «нагрузка» здесь число REST-входов, таблиц и фоновых задач), "
                + "граф вызовов методов, связи через reflection и интерфейсы с реализацией в другом куске (см. `not_built` в карте).\n\n";
    }

    public static String ratingMarkdown(JsonNode rating) {
        JsonNode candidates = rating.path("candidates");
        double maxScore = candidates.size() == 0 ? 1 : candidates.get(0).path("score").asDouble();
        int maxLoad = 0;
        int maxCommits = 0;
        for (JsonNode c : candidates) {
            maxLoad = Math.max(maxLoad, c.path("numbers").path("load").path("value").path("total").asInt());
            maxCommits = Math.max(maxCommits, c.path("numbers").path("change_frequency").path("value").path("commits").asInt());
        }
        JsonNode w = rating.path("weights");
        StringBuilder md = new StringBuilder("# Рейтинг кандидатов в сервисы\n\n");
        md.append(header(rating, "какие куски монолита выгоднее всего выделять первыми и почему. Чем длиннее полоска, тем больше число."));
        md.append("**Как считается балл:** ").append(number(w.path("load").asDouble())).append(" × нагрузка + ")
                .append(number(w.path("change").asDouble())).append(" × частота изменений + ").append(number(w.path("separability").asDouble()))
                .append(" × отделимость. Нагрузка и изменения делятся на максимум по кандидатам, отделимость — доля связей кандидата, ")
                .append("которые остаются внутри него. Веса — предложение системы, утверждает владелец.\n\n");
        JsonNode spread = rating.path("spread");
        if (spread.path("flat").asBoolean()) {
            md.append("**Внимание:** баллы первых десяти отличаются меньше чем на 10 % — явных кандидатов нет (условие остановки ступени 1).\n\n");
        } else {
            md.append("Разброс баллов первых десяти: ").append(Math.round(spread.path("relative_gap").asDouble() * 100))
                    .append(" % — кандидаты различимы.\n\n");
        }
        md.append("## Первые ").append(TOP).append("\n\n| # | Кандидат | Балл | Нагрузка | Изменений за год | Отделимость | Почему здесь |\n|---|---|---|---|---|---|---|\n");
        int shown = 0;
        for (JsonNode c : candidates) {
            if (shown++ == TOP) {
                break;
            }
            JsonNode n = c.path("numbers");
            int load = n.path("load").path("value").path("total").asInt();
            int commits = n.path("change_frequency").path("value").path("commits").asInt();
            double sep = n.path("separability").path("value").path("separability").asDouble();
            md.append("| ").append(c.path("rank").asInt()).append(" | `").append(c.path("candidate").asText()).append("` | `")
                    .append(bar(c.path("score").asDouble(), maxScore)).append("` ").append(number(c.path("score").asDouble())).append(" | `")
                    .append(bar(load, maxLoad)).append("` ").append(load).append(" | `").append(bar(commits, maxCommits)).append("` ").append(commits)
                    .append(" | `").append(bar(sep, 1.0)).append("` ").append(number(sep)).append(" | ").append(c.path("why").asText()).append(" |\n");
        }
        md.append("\n## Разбор балла первых ").append(TOP).append("\n\n");
        shown = 0;
        for (JsonNode c : candidates) {
            if (shown++ == TOP) {
                break;
            }
            JsonNode t = c.path("score_terms");
            JsonNode n = c.path("numbers");
            md.append("### ").append(c.path("rank").asInt()).append(". `").append(c.path("candidate").asText()).append("` — балл ")
                    .append(number(c.path("score").asDouble())).append("\n\n| Слагаемое | Входы | Значение | Нормировано | × вес | Вклад |\n|---|---|---|---|---|---|\n");
            JsonNode lv = n.path("load").path("value");
            md.append("| Нагрузка (`load_source: static`) | REST ").append(lv.path("rest_endpoints").asInt()).append(" + таблиц ")
                    .append(lv.path("tables").asInt()).append(" + задач ").append(lv.path("background_jobs").asInt()).append(" | ")
                    .append(t.path("load").path("value").asInt()).append(" / ").append(t.path("load").path("max").asInt()).append(" | ")
                    .append(number(t.path("load").path("normalized").asDouble())).append(" | ").append(number(t.path("load").path("weight").asDouble()))
                    .append(" | ").append(number(t.path("load").path("contribution").asDouble())).append(" |\n");
            JsonNode cv = n.path("change_frequency").path("value");
            md.append("| Изменения (`history: upstream-apache`) | коммитов ").append(cv.path("commits").asInt()).append(", авторов ")
                    .append(cv.path("authors").asInt()).append(" | ").append(t.path("change").path("value").asInt()).append(" / ")
                    .append(t.path("change").path("max").asInt()).append(" | ").append(number(t.path("change").path("normalized").asDouble()))
                    .append(" | ").append(number(t.path("change").path("weight").asDouble())).append(" | ")
                    .append(number(t.path("change").path("contribution").asDouble())).append(" |\n");
            JsonNode sv = n.path("separability").path("value");
            md.append("| Отделимость (карта, code) | внутри ").append(sv.path("depends_on_internal").asInt()).append(", внутрь ")
                    .append(sv.path("depends_on_in").asInt()).append(", наружу ").append(sv.path("depends_on_out").asInt()).append(" | ")
                    .append(number(sv.path("separability").asDouble())).append(" | ").append(number(t.path("separability").path("normalized").asDouble()))
                    .append(" | ").append(number(t.path("separability").path("weight").asDouble())).append(" | ")
                    .append(number(t.path("separability").path("contribution").asDouble())).append(" |\n");
            JsonNode extra = n.path("not_in_score").path("value");
            List<String> parts = new ArrayList<>();
            extra.fields().forEachRemaining(e -> parts.add(EXTRA.getOrDefault(e.getKey(), e.getKey()) + " " + e.getValue().asInt()));
            md.append("\nВ балл не входят (связи через границу кандидата): ").append(String.join(", ", parts)).append(".\n");
            List<String> clients = new ArrayList<>();
            n.path("not_in_score").path("client_of").fields().forEachRemaining(e -> clients.add("`" + e.getKey() + "` " + e.getValue().asInt()));
            md.append(clients.isEmpty() ? "" : "\nКлиент других кусков (отправляет им команды): " + String.join(", ", clients) + ".\n").append("\n");
        }
        md.append("## Предложено рассматривать вместе\n\nПравило: ").append(rating.path("merge_rule").asText()).append(".\n\n");
        JsonNode merges = rating.path("merges");
        if (merges.size() == 0) {
            md.append("Таких пар нет.\n\n");
        } else {
            md.append("| Куски | Записи в таблицы друг друга | Команды первого второму | Команды второго первому | Всего |\n|---|---|---|---|---|\n");
            for (JsonNode m : merges) {
                md.append("| `").append(m.path("pieces").get(0).asText()).append("` + `").append(m.path("pieces").get(1).asText()).append("` | ")
                        .append(m.path("table_writes").asInt()).append(" | ").append(m.path("commands_a_to_b").asInt()).append(" | ")
                        .append(m.path("commands_b_to_a").asInt()).append(" | ").append(m.path("total").asInt()).append(" |\n");
            }
            md.append("\n");
        }
        md.append("## Остальные кандидаты\n\n| # | Кандидат | Балл | Нагрузка | Изменений | Отделимость |\n|---|---|---|---|---|---|\n");
        shown = 0;
        for (JsonNode c : candidates) {
            if (shown++ < TOP) {
                continue;
            }
            JsonNode n = c.path("numbers");
            md.append("| ").append(c.path("rank").asInt()).append(" | `").append(c.path("candidate").asText()).append("` | ")
                    .append(number(c.path("score").asDouble())).append(" | ").append(n.path("load").path("value").path("total").asInt()).append(" | ")
                    .append(n.path("change_frequency").path("value").path("commits").asInt()).append(" | ")
                    .append(number(n.path("separability").path("value").path("separability").asDouble())).append(" |\n");
        }
        md.append("\n## Не ранжируются: меньше ").append(rating.path("min_classes").asInt()).append(" классов\n\n");
        List<String> small = new ArrayList<>();
        rating.path("not_ranked").forEach(c -> small.add("`" + c.path("candidate").asText() + "` (" + c.path("classes").asInt() + ")"));
        md.append(small.isEmpty() ? "Нет." : String.join(", ", small)).append("\n");
        return md.toString();
    }

    /**
     * Схема Mermaid: первые {@value #TOP} кандидатов и их соседи. Кусок, от которого зависит не меньше половины первых
     * кандидатов (и не меньше {@value #SHARED_MIN}), — общий: на схеме он стянул бы к себе все стрелки, поэтому вынесен в
     * таблицу под схемой. У каждого кандидата — до {@value #NEIGHBORS_PER_CANDIDATE} остальных соседей с наибольшим числом
     * связей {@code depends_on}; подпись — это число из {@code rating.json} (у соседа из объединённого кандидата — сумма по
     * его кускам). Стрелки в обе стороны, у каждой — число связей в её сторону ({@code neighbors_out} и остаток). Пара
     * выбирается один раз, узлов не больше {@value #MAX_NODES}.
     */
    public static String piecesMarkdown(JsonNode rating) {
        JsonNode candidates = rating.path("candidates");
        // кусок, входящий в объединённого кандидата, показывается этим кандидатом; связи с ним складываются
        Map<String, String> candidateOf = new LinkedHashMap<>();
        candidates.forEach(c -> c.path("pieces").forEach(p -> candidateOf.put(p.asText(), c.path("candidate").asText())));
        Map<String, String> label = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> byTop = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> outTop = new LinkedHashMap<>();
        for (JsonNode c : candidates) {
            if (byTop.size() == TOP) {
                break;
            }
            String name = c.path("candidate").asText();
            label.put(name, "#" + c.path("rank").asInt() + " " + name + "<br/>балл " + number(c.path("score").asDouble()));
            Map<String, Integer> byNeighbor = new LinkedHashMap<>();
            c.path("numbers").path("separability").path("inputs").path("neighbors").fields()
                    .forEachRemaining(e -> byNeighbor.merge(candidateOf.getOrDefault(e.getKey(), e.getKey()), e.getValue().asInt(), Integer::sum));
            byTop.put(name, byNeighbor);
            Map<String, Integer> out = new LinkedHashMap<>();
            c.path("numbers").path("separability").path("inputs").path("neighbors_out").fields()
                    .forEachRemaining(e -> out.merge(candidateOf.getOrDefault(e.getKey(), e.getKey()), e.getValue().asInt(), Integer::sum));
            outTop.put(name, out);
        }
        Map<String, Integer> usage = new LinkedHashMap<>();
        byTop.values().forEach(m -> m.keySet().stream().filter(k -> !byTop.containsKey(k)).forEach(k -> usage.merge(k, 1, Integer::sum)));
        int sharedMin = Math.max(SHARED_MIN, (byTop.size() + 1) / 2);
        // общие куски: сначала те, от которых зависит больше кандидатов
        Set<String> shared = new LinkedHashSet<>();
        usage.entrySet().stream().filter(e -> e.getValue() >= sharedMin)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> shared.add(e.getKey()));
        Set<String> nodes = new LinkedHashSet<>(byTop.keySet());
        List<String[]> edges = new ArrayList<>();
        Set<String> drawn = new LinkedHashSet<>();
        byTop.forEach((name, byNeighbor) -> {
            List<Map.Entry<String, Integer>> neighbors = new ArrayList<>(byNeighbor.entrySet());
            neighbors.sort(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
            int taken = 0;
            for (Map.Entry<String, Integer> nb : neighbors) {
                String other = nb.getKey();
                String pair = name.compareTo(other) < 0 ? name + "\u0001" + other : other + "\u0001" + name;
                if (taken == NEIGHBORS_PER_CANDIDATE || shared.contains(other) || drawn.contains(pair)
                        || !nodes.contains(other) && nodes.size() >= MAX_NODES) {
                    continue;
                }
                drawn.add(pair);
                nodes.add(other);
                label.putIfAbsent(other, other);
                // стрелка — кто от кого зависит; число — связи в эту сторону
                int out = outTop.get(name).getOrDefault(other, 0);
                if (out > 0) {
                    edges.add(new String[] { name, other, String.valueOf(out) });
                }
                if (nb.getValue() - out > 0) {
                    edges.add(new String[] { other, name, String.valueOf(nb.getValue() - out) });
                }
                taken++;
            }
        });
        Map<String, String> id = new LinkedHashMap<>();
        nodes.forEach(n -> id.put(n, "n" + id.size()));
        StringBuilder md = new StringBuilder("# Куски и связи между ними\n\n");
        md.append(header(rating, "первые " + TOP + " кандидатов (жирная рамка) и их ближайшие соседи по коду. Стрелка идёт от куска, который "
                + "зависит, к куску, от которого он зависит; число — сколько связей `depends_on` в эту сторону. Общие куски, от которых зависят почти все, "
                + "вынесены в таблицу под схемой. Не больше " + MAX_NODES + " узлов."));
        md.append("```mermaid\ngraph LR\n");
        for (String n : nodes) {
            md.append("    ").append(id.get(n)).append("[\"").append(label.get(n)).append("\"]\n");
        }
        for (String[] e : edges) {
            md.append("    ").append(id.get(e[0])).append(" -- \"").append(e[2]).append("\" --> ").append(id.get(e[1])).append("\n");
        }
        md.append("    classDef top stroke-width:3px\n");
        for (String t : byTop.keySet()) {
            md.append("    class ").append(id.get(t)).append(" top\n");
        }
        md.append("```\n\n## Общие куски\n\n");
        if (shared.isEmpty()) {
            md.append("Нет: ни от одного куска не зависят ").append(sharedMin).append(" или больше первых кандидатов.\n");
        } else {
            md.append("От этих кусков зависят ").append(sharedMin).append(" или больше первых кандидатов. Число — связи `depends_on` в обе стороны.\n\n")
                    .append("| Общий кусок | Кандидаты и связи |\n|---|---|\n");
            for (String sh : shared) {
                List<String> parts = new ArrayList<>();
                byTop.forEach((name, m) -> {
                    if (m.containsKey(sh)) {
                        parts.add("`" + name + "` " + m.get(sh));
                    }
                });
                md.append("| `").append(sh).append("` | ").append(String.join(", ", parts)).append(" |\n");
            }
        }
        md.append("\n## Схема списком\n\n");
        for (String[] e : edges) {
            md.append("- `").append(e[0]).append("` → `").append(e[1]).append("`: ").append(e[2]).append("\n");
        }
        return md.toString();
    }
}
