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
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Строка рейтинга одного куска: три числа без сводного балла. У каждого числа в файле лежат формула и входы.
 */
public final class Rating {

    private final MapFile map;
    private final Map<String, Object> numbers = new LinkedHashMap<>();

    private Rating(MapFile map) {
        this.map = map;
    }

    public static Rating of(MapFile map, Path repo) throws IOException {
        Rating rating = new Rating(map);
        rating.load();
        rating.changes(repo);
        rating.separability();
        return rating;
    }

    @SuppressWarnings("unchecked")
    public int value(String number, String part) {
        return (Integer) ((Map<String, Object>) ((Map<String, Object>) numbers.get(number)).get("value")).get(part);
    }

    private void load() {
        List<String> endpoints = ids(map.nodesOfKind("rest_endpoint", true));
        List<String> tables = ids(map.nodesOfKind("table", true));
        numbers.put("load", number(Map.of("load_source", "static"),
                "rest_endpoints = узлы rest_endpoint куска; tables = узлы table куска. Заменитель нагрузки, а не нагрузка: runtime-метрик нет",
                ordered("rest_endpoints", endpoints.size(), "tables", tables.size()), ordered("rest_endpoints", endpoints, "tables", tables)));
    }

    private void changes(Path repo) throws IOException {
        Set<String> files = new TreeSet<>();
        map.nodesOfKind("class", true).forEach(n -> {
            if (n.attrs().containsKey("path")) {
                files.add(n.attrs().get("path"));
            }
        });
        GitHistory.Changes changes = GitHistory.changes(repo, map.commit(), files);
        numbers.put("change_frequency", number(Map.of("history", "upstream-apache"),
                "commits = коммиты без слияний с датой коммита в окне [until - " + GitHistory.WINDOW_DAYS
                        + " дней, until], затронувшие хотя бы один файл класса куска по пути на коммите карты, по всей истории без упрощения (как git log --full-history); authors = разные адреса почты авторов этих коммитов. История форка описывает сообщество Apache; переименованные файлы до переименования не учтены",
                ordered("commits", changes.commits().size(), "authors", changes.authors()),
                ordered("map_commit", map.commit(), "until", changes.until(), "since", changes.since(), "piece_files", changes.files(),
                        "commit_shas", changes.commits())));
    }

    private void separability() {
        List<String> in = edges(e -> e.kind().equals("depends_on") && !map.inPiece(e.from()) && map.inPiece(e.to()));
        List<String> out = edges(e -> e.kind().equals("depends_on") && map.inPiece(e.from()) && !map.inPiece(e.to()));
        List<String> writes = edges(e -> (e.kind().equals("sql_write") || e.kind().equals("accesses_table")) && !map.inPiece(e.from())
                && map.inPiece(e.to()));
        Set<String> commands = new TreeSet<>();
        map.edges().stream().filter(e -> e.kind().equals("handled_by") && e.from().startsWith("command:") && map.inPiece(e.from())
                && !map.inPiece(e.to())).forEach(e -> commands.add(e.from()));
        numbers.put("separability", number(Map.of("source", "map"),
                "depends_on_in = связи depends_on снаружи в кусок; depends_on_out = из куска наружу; foreign_table_writes = связи sql_write и accesses_table от класса вне куска к таблице куска; commands_handled_outside = команды куска, у которых есть обработчик вне куска. Связи только классового уровня, чего нет в карте (not_built), здесь нет",
                ordered("depends_on_in", in.size(), "depends_on_out", out.size(), "foreign_table_writes", writes.size(),
                        "commands_handled_outside", commands.size()),
                ordered("foreign_table_writes", writes, "commands_handled_outside", List.copyOf(commands), "depends_on_in", in,
                        "depends_on_out", out)));
    }

    private List<String> edges(Predicate<CodeMap.Edge> filter) {
        return map.edges().stream().filter(filter).map(e -> e.from() + " -> " + e.to() + " @ " + e.path() + ":" + e.line()).toList();
    }

    private static List<String> ids(List<CodeMap.Node> nodes) {
        return nodes.stream().map(CodeMap.Node::id).toList();
    }

    private static Map<String, Object> ordered(Object... keyValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            result.put((String) keyValues[i], keyValues[i + 1]);
        }
        return result;
    }

    private static Map<String, Object> number(Map<String, String> source, String formula, Map<String, Object> value,
            Map<String, Object> inputs) {
        Map<String, Object> result = new LinkedHashMap<>(source);
        result.put("formula", formula);
        result.put("value", value);
        result.put("inputs", inputs);
        return result;
    }

    public String toJson() throws IOException {
        Map<String, Object> root = ordered("schema", 1, "piece", map.piece(), "commit", map.commit(), "aggregate_score",
                "не вводится: на одном куске ранжировать нечего, формулу свёртки предлагает срез 3", "numbers", numbers);
        return new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(root) + "\n";
    }

    /** Короткий вид для issue и отчёта: значения, пометки источника и формулы; входы — в rating.json. */
    @SuppressWarnings("unchecked")
    public String toMarkdown() {
        StringBuilder md = new StringBuilder("## Рейтинг куска `" + map.piece() + "`\n\nКоммит карты: `" + map.commit()
                + "`. Сводного балла нет. Входы каждого числа — в `rating.json`.\n\n| Число | Значение | Источник | Как получено |\n|---|---|---|---|\n");
        Map<String, String> titles = ordered("load", "Нагрузка", "change_frequency", "Частота изменений", "separability", "Отделимость")
                .entrySet().stream().collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), (String) e.getValue()), Map::putAll);
        for (Map.Entry<String, String> title : titles.entrySet()) {
            Map<String, Object> n = (Map<String, Object>) numbers.get(title.getKey());
            StringBuilder value = new StringBuilder();
            ((Map<String, Object>) n.get("value")).forEach((k, v) -> value.append(value.isEmpty() ? "" : ", ").append(k).append(" = ").append(v));
            String source = n.entrySet().stream().filter(e -> Set.of("load_source", "history", "source").contains(e.getKey()))
                    .map(e -> "`" + e.getKey() + ": " + e.getValue() + "`").findFirst().orElse("");
            md.append("| ").append(title.getValue()).append(" | ").append(value).append(" | ").append(source).append(" | ")
                    .append(n.get("formula")).append(" |\n");
        }
        return md.toString();
    }
}
