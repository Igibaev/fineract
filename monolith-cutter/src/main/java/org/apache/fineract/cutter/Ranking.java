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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Рейтинг кандидатов в сервисы по карте всего монолита (срез 3, T3.5). Кандидат — кусок или группа кусков, которые
 * предложено рассматривать вместе (принцип 5 ТЗ). У каждого числа в {@code rating.json} есть формула, значение, входы и
 * пометка источника. Сводный балл — взвешенная сумма трёх нормированных чисел, веса в {@code cutter.yaml}. Связи по
 * истории, дубли и подозрительные связи в балл не входят и показаны отдельно. LLM не используется.
 */
public final class Ranking {

    static final String SCORE_FORMULA = "score = w_load * load / max_load + w_change * commits / max_commits + w_separability * separability; "
            + "max — по ранжируемым кандидатам; separability = 1 - (depends_on_in + depends_on_out) / (depends_on_internal + depends_on_in + depends_on_out)";

    private final MapFile map;
    private final GitHistory.Window window;
    private final double wLoad;
    private final double wChange;
    private final double wSeparability;
    private final int minClasses;
    private final int mergeMinLinks;
    private final Map<String, String> piece = new HashMap<>();
    private final Map<String, Integer> classes = new TreeMap<>();
    private final Map<String, String> filePiece = new HashMap<>();

    private Ranking(MapFile map, GitHistory.Window window, CutterConfig config) {
        this.map = map;
        this.window = window;
        this.wLoad = config.number("rating", "weight_load");
        this.wChange = config.number("rating", "weight_change");
        this.wSeparability = config.number("rating", "weight_separability");
        this.minClasses = (int) config.number("rating", "min_classes");
        this.mergeMinLinks = (int) config.number("rating", "merge_min_links");
        for (CodeMap.Node node : map.nodes().values()) {
            String key = node.attrs().get("piece");
            if (key != null) {
                piece.put(node.id(), key);
                if (node.kind().equals("class")) {
                    classes.merge(key, 1, Integer::sum);
                    if (node.attrs().containsKey("path")) {
                        filePiece.put(node.attrs().get("path"), key);
                    }
                }
            }
        }
    }

    /**
     * Связь двух кусков для объединения (принцип 5 ТЗ — транзакция через границу): записи в таблицы друг друга в любую
     * сторону и команды, но команды — только если они идут в обе стороны. Команды в одну сторону — это клиент соседа: при
     * разрезе они станут вызовом его API, а не общей транзакцией.
     */
    public record Merge(String a, String b, int tableWrites, int commandsAtoB, int commandsBtoA) {

        int commands() {
            return commandsAtoB > 0 && commandsBtoA > 0 ? commandsAtoB + commandsBtoA : 0;
        }

        int total() {
            return tableWrites + commands();
        }
    }

    public static Map<String, Object> rate(MapFile map, GitHistory.Window window, CutterConfig config) {
        return new Ranking(map, window, config).build();
    }

    private Map<String, Object> build() {
        List<Merge> merges = merges();
        Map<String, String> group = new TreeMap<>();
        classes.keySet().forEach(k -> group.put(k, k));
        for (Merge m : merges) {
            if (m.total() >= mergeMinLinks) {
                union(group, m.a(), m.b());
            }
        }
        Map<String, Set<String>> candidates = new TreeMap<>();
        classes.keySet().forEach(k -> candidates.computeIfAbsent(find(group, k), x -> new TreeSet<>()).add(k));

        List<Map<String, Object>> ranked = new ArrayList<>();
        List<Map<String, Object>> notRanked = new ArrayList<>();
        Map<String, Raw> raws = new TreeMap<>();
        for (Set<String> pieces : candidates.values()) {
            Raw raw = raw(pieces);
            if (raw.classes < minClasses) {
                notRanked.add(ordered("candidate", raw.name, "classes", raw.classes));
            } else {
                raws.put(raw.name, raw);
            }
        }
        int maxLoad = raws.values().stream().mapToInt(Raw::load).max().orElse(1);
        int maxCommits = raws.values().stream().mapToInt(r -> r.commits.size()).max().orElse(1);
        for (Raw raw : raws.values()) {
            ranked.add(candidate(raw, Math.max(maxLoad, 1), Math.max(maxCommits, 1)));
        }
        ranked.sort(Comparator.comparing((Map<String, Object> c) -> (Double) c.get("score")).reversed()
                .thenComparing(c -> (String) c.get("candidate")));
        for (int i = 0; i < ranked.size(); i++) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("rank", i + 1);
            c.putAll(ranked.get(i));
            ranked.set(i, c);
        }
        List<Map<String, Object>> mergeList = new ArrayList<>();
        merges.stream().filter(m -> m.total() >= mergeMinLinks).forEach(m -> mergeList.add(ordered("pieces", List.of(m.a(), m.b()),
                "table_writes", m.tableWrites(), "commands_a_to_b", m.commandsAtoB(), "commands_b_to_a", m.commandsBtoA(), "total", m.total())));

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", 2);
        root.put("commit", map.commit());
        root.put("score_formula", SCORE_FORMULA);
        root.put("weights", ordered("load", wLoad, "change", wChange, "separability", wSeparability));
        root.put("min_classes", minClasses);
        root.put("merge_rule", "куски с суммой (записи в таблицы друг друга в любую сторону + команды, если они идут в обе стороны) >= "
                + mergeMinLinks + " рассматриваются вместе, по транзитивности; команды в одну сторону — клиент соседа, не объединение");
        root.put("spread", spread(ranked));
        root.put("candidates", ranked);
        root.put("merges", mergeList);
        root.put("not_ranked", notRanked);
        return root;
    }

    // --- объединение -----------------------------------------------------------------------------------------

    private List<Merge> merges() {
        Map<String, int[]> pairs = new TreeMap<>();
        for (CodeMap.Edge e : map.edges()) {
            boolean write = e.kind().equals("sql_write") || e.kind().equals("accesses_table");
            boolean command = e.kind().equals("dispatches_command");
            if (!write && !command) {
                continue;
            }
            String a = piece.get(e.from());
            String b = piece.get(e.to());
            if (a == null || b == null || a.equals(b)) {
                continue;
            }
            boolean forward = a.compareTo(b) < 0;
            String key = forward ? a + "\u0001" + b : b + "\u0001" + a;
            pairs.computeIfAbsent(key, k -> new int[3])[write ? 0 : forward ? 1 : 2]++;
        }
        List<Merge> result = new ArrayList<>();
        pairs.forEach((k, v) -> {
            String[] ab = k.split("\u0001");
            result.add(new Merge(ab[0], ab[1], v[0], v[1], v[2]));
        });
        return result;
    }

    private static String find(Map<String, String> parent, String x) {
        String p = parent.get(x);
        return p.equals(x) ? x : find(parent, p);
    }

    private static void union(Map<String, String> parent, String a, String b) {
        String ra = find(parent, a);
        String rb = find(parent, b);
        if (!ra.equals(rb)) {
            if (ra.compareTo(rb) < 0) {
                parent.put(rb, ra);
            } else {
                parent.put(ra, rb);
            }
        }
    }

    // --- числа кандидата -------------------------------------------------------------------------------------

    private record Raw(String name, Set<String> pieces, int classes, List<String> rest, List<String> tables, List<String> jobs,
            List<String> commits, int authors, int internal, int in, int out, Map<String, Integer> neighbors, Map<String, Integer> neighborsIn, Map<String, Integer> neighborsOut,
            Map<String, Integer> extra,
            Map<String, Integer> clientOf) {

        int load() {
            return rest.size() + tables.size() + jobs.size();
        }

        double separability() {
            int all = internal + in + out;
            return all == 0 ? 1.0 : 1.0 - (double) (in + out) / all;
        }
    }

    private Raw raw(Set<String> sortedPieces) {
        // HashSet: contains(null) — false для узлов без куска, TreeSet бросил бы исключение
        Set<String> pieces = new java.util.HashSet<>(sortedPieces);
        String name = String.join(" + ", sortedPieces);
        int classCount = pieces.stream().mapToInt(p -> classes.getOrDefault(p, 0)).sum();
        List<String> rest = new ArrayList<>();
        List<String> tables = new ArrayList<>();
        List<String> jobs = new ArrayList<>();
        for (CodeMap.Node n : map.nodes().values()) {
            if (!pieces.contains(n.attrs().get("piece"))) {
                continue;
            }
            switch (n.kind()) {
                case "rest_endpoint" -> rest.add(n.id());
                case "table" -> tables.add(n.id());
                case "class" -> {
                    if (n.attrs().containsKey("background_job")) {
                        jobs.add(n.id());
                    }
                }
                default -> {
                }
            }
        }
        List<String> commits = new ArrayList<>();
        Set<String> authors = new TreeSet<>();
        for (GitHistory.Commit c : window.commits()) {
            if (c.files().stream().map(filePiece::get).anyMatch(pieces::contains)) {
                commits.add(c.sha());
                authors.add(c.author());
            }
        }
        int internal = 0;
        int in = 0;
        int out = 0;
        Map<String, Integer> neighbors = new TreeMap<>();
        Map<String, Integer> neighborsIn = new TreeMap<>();
        Map<String, Integer> neighborsOut = new TreeMap<>();
        Map<String, Integer> extra = new LinkedHashMap<>();
        Map<String, Integer> clientOf = new TreeMap<>();
        for (String k : List.of("table_writes_from_outside_code", "table_writes_from_outside_suspected", "commands_across_code",
                "changes_with_across_history", "duplicates_across_code", "dynamic_lookups_suspected", "injects_across_code",
                "injects_across_suspected")) {
            extra.put(k, 0);
        }
        for (CodeMap.Edge e : map.edges()) {
            String a = piece.get(e.from());
            String b = piece.get(e.to());
            boolean fromIn = pieces.contains(a);
            boolean toIn = pieces.contains(b);
            switch (e.kind()) {
                case "depends_on" -> {
                    if (fromIn && toIn) {
                        internal++;
                    } else if (toIn && a != null) {
                        in++;
                        neighbors.merge(a, 1, Integer::sum);
                        neighborsIn.merge(a, 1, Integer::sum);
                    } else if (fromIn && b != null) {
                        out++;
                        neighbors.merge(b, 1, Integer::sum);
                        neighborsOut.merge(b, 1, Integer::sum);
                    }
                }
                case "accesses_table" -> count(extra, "table_writes_from_outside_code", toIn && !fromIn);
                case "sql_write" -> count(extra, "table_writes_from_outside_suspected", toIn && !fromIn);
                case "dispatches_command" -> {
                    count(extra, "commands_across_code", fromIn != toIn && a != null && b != null);
                    if (fromIn && !toIn && b != null) {
                        clientOf.merge(b, 1, Integer::sum);
                    }
                }
                case "changes_with" -> count(extra, "changes_with_across_history", fromIn != toIn);
                case "duplicates" -> count(extra, "duplicates_across_code", fromIn != toIn);
                case "dynamic_lookup" -> count(extra, "dynamic_lookups_suspected", fromIn);
                case "injects" -> count(extra, e.origin() == CodeMap.Origin.CODE ? "injects_across_code" : "injects_across_suspected",
                        fromIn != toIn && a != null && b != null);
                default -> {
                }
            }
        }
        return new Raw(name, sortedPieces, classCount, rest, tables, jobs, commits, authors.size(), internal, in, out, neighbors, neighborsIn, neighborsOut, extra,
                clientOf);
    }

    private static void count(Map<String, Integer> extra, String key, boolean condition) {
        if (condition) {
            extra.merge(key, 1, Integer::sum);
        }
    }

    private Map<String, Object> candidate(Raw r, int maxLoad, int maxCommits) {
        double loadNorm = round((double) r.load() / maxLoad);
        double changeNorm = round((double) r.commits.size() / maxCommits);
        double separability = round(r.separability());
        double loadTerm = round(wLoad * loadNorm);
        double changeTerm = round(wChange * changeNorm);
        double sepTerm = round(wSeparability * separability);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("candidate", r.name);
        c.put("pieces", List.copyOf(r.pieces));
        c.put("classes", r.classes);
        c.put("score", round(loadTerm + changeTerm + sepTerm));
        c.put("score_terms", ordered("load", term(wLoad, r.load(), maxLoad, loadNorm, loadTerm), "change",
                term(wChange, r.commits.size(), maxCommits, changeNorm, changeTerm), "separability",
                ordered("weight", wSeparability, "value", separability, "normalized", separability, "contribution", sepTerm)));
        c.put("why", why(r, loadNorm, changeNorm, separability));
        Map<String, Object> numbers = new LinkedHashMap<>();
        numbers.put("load", ordered("load_source", "static", "formula",
                "total = rest_endpoints + tables + background_jobs (узлы кандидата). Заменитель нагрузки, а не нагрузка: runtime-метрик нет",
                "value", ordered("rest_endpoints", r.rest.size(), "tables", r.tables.size(), "background_jobs", r.jobs.size(), "total", r.load()),
                "inputs", ordered("rest_endpoints", r.rest, "tables", r.tables, "background_jobs", r.jobs)));
        numbers.put("change_frequency", ordered("history", "upstream-apache", "formula",
                "commits = коммиты окна истории, затронувшие файл класса кандидата; authors = разные адреса авторов (в файле только число)",
                "value", ordered("commits", r.commits.size(), "authors", r.authors), "inputs", ordered("commit_shas", r.commits)));
        numbers.put("separability", ordered("source", "map, связи depends_on (code)", "formula",
                "separability = 1 - (in + out) / (internal + in + out); neighbors — число связей depends_on с каждым соседним куском в обе стороны; neighbors_in — от соседа к кандидату, neighbors_out — от кандидата к соседу",
                "value", ordered("depends_on_internal", r.internal, "depends_on_in", r.in, "depends_on_out", r.out, "separability", separability),
                "inputs", ordered("neighbors", r.neighbors, "neighbors_in", r.neighborsIn, "neighbors_out", r.neighborsOut)));
        numbers.put("not_in_score", ordered("formula",
                "связи через границу кандидата по видам; источник в имени (code, suspected, history); в балл не входят. "
                        + "client_of — кандидат клиент куска: число команд, которые он отправляет этому куску (code)",
                "value", r.extra, "client_of", r.clientOf));
        c.put("numbers", numbers);
        return c;
    }

    private static Map<String, Object> term(double weight, int value, int max, double normalized, double contribution) {
        return ordered("weight", weight, "value", value, "max", max, "normalized", normalized, "contribution", contribution);
    }

    private static String why(Raw r, double loadNorm, double changeNorm, double separability) {
        return "REST-входов, таблиц и задач " + r.load() + " (" + percent(loadNorm) + " от максимума), коммитов за год " + r.commits.size() + " ("
                + percent(changeNorm) + "), авторов " + r.authors + "; внутри кандидата " + percent(separability) + " его связей по коду";
    }

    private static String percent(double share) {
        return Math.round(share * 100) + " %";
    }

    private static Map<String, Object> spread(List<Map<String, Object>> ranked) {
        List<Double> top = ranked.stream().limit(10).map(c -> (Double) c.get("score")).toList();
        if (top.isEmpty()) {
            return ordered("top10_max", 0.0, "top10_min", 0.0, "relative_gap", 0.0, "flat", true);
        }
        double max = top.get(0);
        double min = top.get(top.size() - 1);
        double gap = max == 0 ? 0 : round((max - min) / max);
        return ordered("rule", "flat = баллы первых десяти отличаются меньше чем на 10 % (условие остановки ступени 1)", "top10_max", max,
                "top10_min", min, "relative_gap", gap, "flat", gap < 0.10);
    }

    static double round(double value) {
        return new BigDecimal(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }

    static Map<String, Object> ordered(Object... keyValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            result.put((String) keyValues[i], keyValues[i + 1]);
        }
        return result;
    }

    public static String toJson(Map<String, Object> rating) throws IOException {
        return new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(rating) + "\n";
    }
}
