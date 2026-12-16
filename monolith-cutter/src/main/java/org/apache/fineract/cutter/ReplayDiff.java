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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Сравнение записи и воспроизведения прогона на стенде (срез 7, T7.3): снимки таблиц {@code db/<table>.csv} (заголовок и
 * строки, как их выгружает {@code psql \copy ... csv header}) и, если есть в обеих папках, ответы {@code responses.jsonl}.
 *
 * Строки таблицы сопоставляются по первому столбцу (выгрузка идёт {@code order by 1}, обычно это {@code id}); при
 * повторе ключа — по строке целиком. Столбцы из файла нормализации ({@code ignore_columns: {table: [{column, reason}]}},
 * таблица {@code "*"} — для всех) не сравниваются; в имени столбца {@code *} означает любую строку ({@code *_id}).
 * Столбцы из {@code json_columns} (тот же формат) разбираются как JSON и сравниваются с ключами объектов по алфавиту.
 * Если нормализован сам первый столбец (суррогатный {@code id}, порядок выдачи которого между прогонами не
 * гарантирован), ключа у таблицы нет: строки сравниваются как мультимножество, ключ в отчёте — {@code *}.
 * Ответы сравниваются попарно по порядку как JSON.
 *
 * Статусы: PASS — всё совпало; FAIL — есть расхождения; INVALID — сравнивать нечего (нет папки, нет {@code db/},
 * нормализация без причины, битый CSV).
 */
public final class ReplayDiff {

    /** Сколько расхождений одной таблицы попадает в отчёт; остальные только считаются. */
    static final int LIMIT = 50;

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private static final ObjectMapper CANONICAL = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private ReplayDiff() {}

    public record Difference(String kind, String table, String row, String column, String record, String replay) {}

    public record TableResult(String table, boolean matched, int differences, List<Difference> shown) {}

    public record Result(String status, String reason, List<TableResult> tables, int responsesTotal, int responsesMatched,
            List<Difference> responseDifferences) {

        long matchedTables() {
            return tables.stream().filter(TableResult::matched).count();
        }
    }

    /** Сравнивает и пишет {@code diff.json} и {@code diff.md} в {@code outDir}. */
    public static Result run(Path record, Path replay, Path normalize, Path outDir) throws IOException {
        Result result = compare(record, replay, normalize);
        Files.createDirectories(outDir);
        Files.writeString(outDir.resolve("diff.json"), json(result), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("diff.md"), markdown(result), StandardCharsets.UTF_8);
        return result;
    }

    public static Result compare(Path record, Path replay, Path normalize) throws IOException {
        for (Path dir : List.of(record, replay)) {
            if (!Files.isDirectory(dir)) {
                return invalid("нет папки " + dir);
            }
            if (!Files.isDirectory(dir.resolve("db"))) {
                return invalid("нет папки db/ в " + dir);
            }
        }
        Map<String, Set<String>> ignored;
        Map<String, Set<String>> json;
        try {
            ignored = ignoredColumns(normalize);
            json = jsonColumns(normalize);
        } catch (IllegalArgumentException e) {
            return invalid(e.getMessage());
        }
        Set<String> names = new TreeSet<>(tableNames(record.resolve("db")));
        names.addAll(tableNames(replay.resolve("db")));
        List<TableResult> tables = new ArrayList<>();
        try {
            for (String name : names) {
                Set<String> skip = new HashSet<>(ignored.getOrDefault("*", Set.of()));
                skip.addAll(ignored.getOrDefault(name, Set.of()));
                Set<String> canonical = new HashSet<>(json.getOrDefault("*", Set.of()));
                canonical.addAll(json.getOrDefault(name, Set.of()));
                tables.add(compareTable(name, record.resolve("db").resolve(name + ".csv"), replay.resolve("db").resolve(name + ".csv"), skip,
                        canonical));
            }
        } catch (IllegalArgumentException e) {
            return invalid(e.getMessage());
        }
        List<Difference> responseDiffs = new ArrayList<>();
        int[] counts = compareResponses(record.resolve("responses.jsonl"), replay.resolve("responses.jsonl"), responseDiffs);
        boolean pass = tables.stream().allMatch(TableResult::matched) && responseDiffs.isEmpty();
        return new Result(pass ? "PASS" : "FAIL", "", tables, counts[0], counts[1], responseDiffs);
    }

    private static Result invalid(String reason) {
        return new Result("INVALID", reason, List.of(), 0, 0, List.of());
    }

    static Map<String, Set<String>> ignoredColumns(Path normalize) throws IOException {
        return columns(normalize, "ignore_columns");
    }

    /** Столбцы с JSON, которые сравниваются в каноническом виде (ключи объектов по алфавиту). */
    static Map<String, Set<String>> jsonColumns(Path normalize) throws IOException {
        return columns(normalize, "json_columns");
    }

    private static Map<String, Set<String>> columns(Path normalize, String section) throws IOException {
        Map<String, Set<String>> result = new TreeMap<>();
        if (normalize == null) {
            return result;
        }
        if (!Files.isRegularFile(normalize)) {
            throw new IllegalArgumentException("нет файла нормализации " + normalize);
        }
        JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(normalize.toFile());
        JsonNode tables = root == null ? null : root.path(section);
        if (tables == null || !tables.isObject()) {
            return result;
        }
        for (Map.Entry<String, JsonNode> table : tables.properties()) {
            for (JsonNode entry : table.getValue()) {
                String column = entry.path("column").asText("");
                if (column.isBlank() || entry.path("reason").asText("").isBlank()) {
                    throw new IllegalArgumentException("нормализация " + table.getKey() + ": у каждой строки нужны column и reason");
                }
                result.computeIfAbsent(table.getKey(), k -> new TreeSet<>()).add(column);
            }
        }
        return result;
    }

    private static List<String> tableNames(Path db) throws IOException {
        try (Stream<Path> files = Files.list(db)) {
            return files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".csv")).map(n -> n.substring(0, n.length() - 4)).toList();
        }
    }

    private static TableResult compareTable(String name, Path recordFile, Path replayFile, Set<String> skip, Set<String> canonical)
            throws IOException {
        List<Difference> diffs = new ArrayList<>();
        if (!Files.exists(recordFile) || !Files.exists(replayFile)) {
            diffs.add(new Difference("missing_table", name, "", "", Files.exists(recordFile) ? "есть" : "нет",
                    Files.exists(replayFile) ? "есть" : "нет"));
            return result(name, false, diffs);
        }
        Table left = Table.read(recordFile, skip, canonical);
        Table right = Table.read(replayFile, skip, canonical);
        if (!left.header.equals(right.header)) {
            diffs.add(new Difference("columns", name, "", "", String.join(",", left.header), String.join(",", right.header)));
            return result(name, false, diffs);
        }
        Map<String, List<List<String>>> leftByKey = left.byKey();
        Map<String, List<List<String>>> rightByKey = right.byKey();
        Set<String> keys = new TreeSet<>(leftByKey.keySet());
        keys.addAll(rightByKey.keySet());
        for (String key : keys) {
            List<List<String>> l = leftByKey.getOrDefault(key, List.of());
            List<List<String>> r = rightByKey.getOrDefault(key, List.of());
            if (l.size() == 1 && r.size() == 1) {
                for (int c = 0; c < left.header.size(); c++) {
                    if (!l.get(0).get(c).equals(r.get(0).get(c))) {
                        diffs.add(new Difference("cell", name, key, left.header.get(c), l.get(0).get(c), r.get(0).get(c)));
                    }
                }
                continue;
            }
            List<String> lRows = new ArrayList<>(l.stream().map(row -> String.join(",", row)).sorted().toList());
            List<String> rRows = new ArrayList<>(r.stream().map(row -> String.join(",", row)).sorted().toList());
            for (String row : lRows) {
                if (!rRows.remove(row)) {
                    diffs.add(new Difference("missing_row", name, key, "", row, ""));
                }
            }
            for (String row : rRows) {
                diffs.add(new Difference("extra_row", name, key, "", "", row));
            }
        }
        return result(name, diffs.isEmpty(), diffs);
    }

    private static TableResult result(String name, boolean matched, List<Difference> diffs) {
        return new TableResult(name, matched, diffs.size(), List.copyOf(diffs.subList(0, Math.min(LIMIT, diffs.size()))));
    }

    private static int[] compareResponses(Path recordFile, Path replayFile, List<Difference> diffs) throws IOException {
        if (!Files.exists(recordFile) && !Files.exists(replayFile)) {
            return new int[] {0, 0};
        }
        if (!Files.exists(recordFile) || !Files.exists(replayFile)) {
            diffs.add(new Difference("responses_missing", "", "", "", Files.exists(recordFile) ? "есть" : "нет",
                    Files.exists(replayFile) ? "есть" : "нет"));
            return new int[] {0, 0};
        }
        List<String> left = Files.readAllLines(recordFile, StandardCharsets.UTF_8).stream().filter(s -> !s.isBlank()).toList();
        List<String> right = Files.readAllLines(replayFile, StandardCharsets.UTF_8).stream().filter(s -> !s.isBlank()).toList();
        int total = Math.max(left.size(), right.size());
        int matched = 0;
        for (int i = 0; i < total; i++) {
            String l = i < left.size() ? left.get(i) : "";
            String r = i < right.size() ? right.get(i) : "";
            if (!l.isEmpty() && !r.isEmpty() && JSON.readTree(l).equals(JSON.readTree(r))) {
                matched++;
            } else if (diffs.size() < LIMIT) {
                diffs.add(new Difference("response", "", Integer.toString(i + 1), "", l, r));
            } else {
                diffs.add(new Difference("response", "", Integer.toString(i + 1), "", "", ""));
            }
        }
        return new int[] {total, matched};
    }

    static String json(Result result) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("status", result.status());
        root.put("reason", result.reason());
        root.put("tables_total", result.tables().size());
        root.put("tables_matched", result.matchedTables());
        root.put("responses_total", result.responsesTotal());
        root.put("responses_matched", result.responsesMatched());
        ArrayNode tables = root.putArray("tables");
        for (TableResult table : result.tables()) {
            ObjectNode node = tables.addObject();
            node.put("table", table.table());
            node.put("matched", table.matched());
            node.put("differences", table.differences());
            node.set("shown", JSON.valueToTree(table.shown()));
        }
        root.set("response_differences", JSON.valueToTree(result.responseDifferences().subList(0, Math.min(LIMIT, result.responseDifferences().size()))));
        return JSON.writeValueAsString(root) + "\n";
    }

    static String markdown(Result result) {
        StringBuilder md = new StringBuilder();
        List<String> failed = result.tables().stream().filter(t -> !t.matched()).map(TableResult::table).toList();
        String differences = "INVALID".equals(result.status()) ? "сравнение невозможно — " + result.reason()
                : failed.isEmpty() ? "нет" : String.join(", ", failed);
        md.append(result.matchedTables()).append(" из ").append(result.tables().size()).append(" таблиц совпали, расхождения: ")
                .append(differences).append('\n');
        md.append('\n').append("Статус: **").append(result.status()).append("**. Ответы: ").append(result.responsesMatched())
                .append(" из ").append(result.responsesTotal()).append(" совпали.\n");
        List<Difference> shown = new ArrayList<>();
        result.tables().forEach(t -> shown.addAll(t.shown()));
        shown.addAll(result.responseDifferences().subList(0, Math.min(LIMIT, result.responseDifferences().size())));
        if (!shown.isEmpty()) {
            md.append("\n| Вид | Таблица | Строка (ключ) | Столбец | Запись | Воспроизведение |\n|---|---|---|---|---|---|\n");
            for (Difference d : shown) {
                md.append("| ").append(d.kind()).append(" | ").append(cell(d.table())).append(" | ").append(cell(d.row())).append(" | ")
                        .append(cell(d.column())).append(" | ").append(cell(d.record())).append(" | ").append(cell(d.replay())).append(" |\n");
            }
        }
        return md.toString();
    }

    private static String cell(String value) {
        String flat = value.replace("|", "\\|").replace("\n", " ");
        return flat.length() > 120 ? flat.substring(0, 120) + "…" : flat;
    }

    /** Таблица из CSV без нормализованных столбцов. */
    private record Table(List<String> header, List<List<String>> rows, boolean keyed) {

        static Table read(Path file, Set<String> skip, Set<String> canonical) throws IOException {
            List<List<String>> records = parseCsv(Files.readString(file, StandardCharsets.UTF_8), file);
            if (records.isEmpty()) {
                throw new IllegalArgumentException("пустой CSV без заголовка: " + file);
            }
            List<String> fullHeader = records.get(0);
            boolean keyed = !fullHeader.isEmpty() && !skipped(fullHeader.get(0), skip);
            List<Integer> keep = new ArrayList<>();
            for (int i = 0; i < fullHeader.size(); i++) {
                if ((i == 0 && keyed) || !skipped(fullHeader.get(i), skip)) {
                    keep.add(i);
                }
            }
            List<List<String>> rows = new ArrayList<>();
            for (List<String> row : records.subList(1, records.size())) {
                if (row.size() != fullHeader.size()) {
                    throw new IllegalArgumentException("строка CSV не совпадает с заголовком по числу столбцов: " + file);
                }
                rows.add(keep.stream().map(i -> canonical.contains(fullHeader.get(i)) ? canonicalJson(row.get(i), file) : row.get(i)).toList());
            }
            return new Table(keep.stream().map(fullHeader::get).toList(), rows, keyed);
        }

        /** JSON с ключами объектов по алфавиту: порядок ключей (например, из HashMap) между прогонами не гарантирован. */
        static String canonicalJson(String value, Path file) {
            if (value.isEmpty()) {
                return value;
            }
            try {
                return CANONICAL.writeValueAsString(CANONICAL.readValue(value, Object.class));
            } catch (IOException e) {
                throw new IllegalArgumentException("столбец из json_columns не JSON в " + file + ": " + e.getMessage());
            }
        }

        static boolean skipped(String column, Set<String> skip) {
            for (String pattern : skip) {
                if (pattern.equals(column) || (pattern.contains("*") && column.matches(globRegex(pattern)))) {
                    return true;
                }
            }
            return false;
        }

        private static String globRegex(String pattern) {
            return Stream.of(pattern.split("\\*", -1)).map(Pattern::quote).collect(Collectors.joining(".*"));
        }

        Map<String, List<List<String>>> byKey() {
            Map<String, List<List<String>>> result = new LinkedHashMap<>();
            rows.forEach(row -> result.computeIfAbsent(keyed ? row.get(0) : "*", k -> new ArrayList<>()).add(row));
            return result;
        }
    }

    /** CSV по RFC 4180, как его пишет PostgreSQL: кавычки, удвоенные кавычки, переводы строк внутри кавычек. */
    static List<List<String>> parseCsv(String text, Path file) {
        List<List<String>> records = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean any = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    field.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
                any = true;
            } else if (ch == ',') {
                row.add(field.toString());
                field.setLength(0);
                any = true;
            } else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                if (any || field.length() > 0) {
                    row.add(field.toString());
                    records.add(row);
                }
                row = new ArrayList<>();
                field.setLength(0);
                any = false;
            } else {
                field.append(ch);
                any = true;
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("незакрытая кавычка в CSV: " + file);
        }
        if (any || field.length() > 0) {
            row.add(field.toString());
            records.add(row);
        }
        return records;
    }
}
