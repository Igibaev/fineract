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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import org.apache.fineract.cutter.CodeMap.Edge;
import org.apache.fineract.cutter.CodeMap.Node;
import org.apache.fineract.cutter.CodeMap.Origin;

/** Сверка карты с эталоном: для каждого факта эталона говорит, найден ли он в карте и с каким происхождением. */
public final class GoldenComparison {

    public enum Status {
        /** Факт есть в карте с ожидаемым происхождением. */
        FOUND,
        /** Факт есть в карте, но с другим происхождением (code вместо suspected или наоборот). */
        FOUND_OTHER_ORIGIN,
        /** Факта в карте нет. */
        MISSING,
        /** Вид факта сверка не умеет проверять. */
        UNSUPPORTED
    }

    public record Result(String id, String kind, String subject, String object, Status status, String detail) {}

    private final CodeMap map;

    public GoldenComparison(CodeMap map) {
        this.map = map;
    }

    public List<Result> compare(Path goldenFile) throws IOException {
        JsonNode golden = new ObjectMapper().readTree(goldenFile.toFile());
        String goldenPiece = golden.path("piece").asText();
        if (!goldenPiece.equals(map.piece()) && !map.piece().equals(MapBuilder.WHOLE)) {
            throw new IllegalArgumentException("golden is for piece " + goldenPiece + ", map is for " + map.piece());
        }
        List<Result> results = new ArrayList<>();
        for (JsonNode fact : golden.path("facts")) {
            results.add(check(fact));
        }
        return results;
    }

    private Result check(JsonNode fact) {
        String id = fact.path("id").asText();
        String kind = fact.path("kind").asText();
        String subject = fact.path("subject").asText();
        String object = fact.path("object").asText();
        Optional<Edge> edge;
        Origin expected = Origin.CODE;
        switch (kind) {
            case "module_dependency" -> edge = edge("module_depends_on", e -> e.from().equals("module:" + subject) && e.to().equals("module:" + object));
            case "entity_table" -> edge = edge("maps_table", e -> sameClass(e.from(), subject) && e.to().equals("table:" + object));
            case "command_handler" -> edge = edge("handled_by", e -> e.from().equals("command:" + subject) && sameClass(e.to(), object));
            case "command_dispatch" -> edge = edge("dispatches_command",
                    e -> sameClass(e.from(), subject) && object.equals(e.attrs().get("via")));
            case "class_dependency" -> edge = edge("depends_on", e -> e.from().equals("class:" + subject) && e.to().equals("class:" + object));
            case "foreign_table_write" -> {
                expected = Origin.SUSPECTED;
                edge = edge("sql_write", e -> sameClass(e.from(), subject) && e.to().equals("table:" + object));
            }
            case "table_created_in" -> {
                return node(n -> n.id().equals("table:" + subject) && n.attrs().getOrDefault("created_in", "").contains(object + ":"))
                        .map(n -> new Result(id, kind, subject, object, Status.FOUND, n.attrs().get("created_in")))
                        .orElseGet(() -> new Result(id, kind, subject, object, Status.MISSING, ""));
            }
            case "rest_entry" -> {
                return node(n -> n.kind().equals("class") && sameClass(n.id(), subject) && object.equals(n.attrs().get("rest_path")))
                        .map(n -> new Result(id, kind, subject, object, Status.FOUND, n.attrs().getOrDefault("path", "")))
                        .orElseGet(() -> new Result(id, kind, subject, object, Status.MISSING, ""));
            }
            case "typed_command_handler" -> edge = edge("handled_by", e -> e.from().equals("typed_command:" + subject) && sameClass(e.to(), object));
            case "typed_command_dispatch" -> edge = edge("dispatches_command",
                    e -> sameClass(e.from(), subject) && e.to().equals("typed_command:" + object));
            case "job_name_use" -> edge = edge("uses_job_name", e -> sameClass(e.from(), subject) && e.to().equals("job_name:" + object));
            case "injected_implementation" -> edge = edge("depends_on", e -> sameClass(e.from(), subject) && sameClass(e.to(), object));
            case "bean_by_name" -> {
                expected = Origin.SUSPECTED;
                edge = edge("dynamic_lookup", e -> sameClass(e.from(), subject) && sameClass(e.to(), object));
            }
            case "job_table", "jpql_entity_use" -> edge = map.edges().stream()
                    .filter(e -> Set.of("sql_write", "sql_read", "accesses_table").contains(e.kind()))
                    .filter(e -> sameClass(e.from(), subject) && e.to().equals("table:" + object)).findFirst();
            case "background_job" -> {
                return node(n -> n.kind().equals("class") && sameClass(n.id(), subject)
                        && List.of(n.attrs().getOrDefault("background_job", "").split(",")).contains(object))
                        .map(n -> new Result(id, kind, subject, object, Status.FOUND, n.attrs().get("background_job")))
                        .orElseGet(() -> new Result(id, kind, subject, object, Status.MISSING, ""));
            }
            case "boundary_allowed_dependency", "boundary_forbidden_dependency" -> {
                return new Result(id, kind, subject, object, Status.MISSING, "карта не хранит правил границ из тестов монолита");
            }
            default -> {
                return new Result(id, kind, subject, object, Status.UNSUPPORTED, "unknown fact kind");
            }
        }
        if (edge.isEmpty()) {
            return new Result(id, kind, subject, object, Status.MISSING, "");
        }
        Edge found = edge.get();
        Status status = found.origin() == expected ? Status.FOUND : Status.FOUND_OTHER_ORIGIN;
        return new Result(id, kind, subject, object, status, found.origin().json() + " at " + found.path() + ":" + found.line());
    }

    private Optional<Edge> edge(String kind, Predicate<Edge> predicate) {
        return map.edges().stream().filter(e -> e.kind().equals(kind)).filter(predicate).findFirst();
    }

    private Optional<Node> node(Predicate<Node> predicate) {
        return map.nodes().stream().filter(predicate).findFirst();
    }

    /** Класс узла совпадает с именем из эталона: по полному имени, если эталон его даёт, иначе по простому. */
    private static boolean sameClass(String id, String name) {
        return name.contains(".") ? id.equals("class:" + name) : simpleName(id).equals(name);
    }

    private static String simpleName(String id) {
        return id.substring(id.lastIndexOf('.') + 1);
    }

    /** Отчёт в Markdown: сводка, поимённый список расхождений и полная таблица. */
    public static String report(List<Result> results, CodeMap map, String commit) {
        Map<Status, Integer> totals = new TreeMap<>();
        results.forEach(r -> totals.merge(r.status(), 1, Integer::sum));
        StringBuilder out = new StringBuilder();
        out.append("# Сверка карты с эталоном\n\n");
        out.append("Кусок: `").append(map.piece()).append("`. Коммит монолита: `").append(commit).append("`.\n\n");
        out.append("Файл создан командой `stage0` или `measure`, руками не правится.\n\n");
        out.append("## Сводка\n\n| Статус | Фактов |\n|---|---|\n");
        for (Status status : Status.values()) {
            out.append("| ").append(status).append(" | ").append(totals.getOrDefault(status, 0)).append(" |\n");
        }
        out.append("| Всего | ").append(results.size()).append(" |\n\n");
        out.append("## Расхождения\n\n");
        List<Result> bad = results.stream().filter(r -> r.status() != Status.FOUND).toList();
        if (bad.isEmpty()) {
            out.append("Расхождений с эталоном нет.\n\n");
        } else {
            table(out, bad);
        }
        out.append("## Проблемы разбора, о которых сообщила карта\n\n");
        if (map.problems().isEmpty()) {
            out.append("Нет.\n\n");
        } else {
            map.problems().forEach(p -> out.append("- ").append(p).append('\n'));
            out.append('\n');
        }
        out.append("## Все факты\n\n");
        table(out, results);
        return out.toString();
    }

    private static void table(StringBuilder out, List<Result> results) {
        out.append("| Факт | Вид | Что | С чем | Статус | Где в карте |\n|---|---|---|---|---|---|\n");
        for (Result r : results) {
            out.append("| ").append(r.id()).append(" | ").append(r.kind()).append(" | `").append(r.subject()).append("` | `").append(r.object())
                    .append("` | ").append(r.status()).append(" | ").append(r.detail().replace("|", "\\|")).append(" |\n");
        }
        out.append('\n');
    }
}
