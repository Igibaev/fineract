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
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Связность куска «до и после» (срез 6). Новых вычислений над кодом нет: только связи карты, которые судит правило
 * границ ({@link BoundaryDiff#ruled}), через границу куска ({@link Boundary#crosses}).
 *
 * <ul>
 * <li>до/после: две карты; «после» — вторая карта.</li>
 * <li>что если: одна карта; «после» — целевое состояние: связи внутрь куска остаются только в его интерфейс
 * ({@code interface_packages} файла границы, по умолчанию пакет {@code api} куска; REST-точки — тоже интерфейс). Связи
 * наружу остаются как есть: границы соседей этот режим не знает.</li>
 * </ul>
 *
 * Связь считается один раз по концам и виду (как в {@link BoundaryDiff}). Сосед — кусок по {@link Pieces}; у таблиц и
 * команд вне куска владельца карта не знает, они собраны в соседей {@code (таблицы)} и {@code (команды)}.
 */
public final class Coupling {

    static final Set<String> WRITE_KINDS = Set.of("accesses_table", "sql_write", "maps_table");
    static final Set<String> COMMAND_KINDS = Set.of("dispatches_command", "handled_by");
    static final int SHARED_MIN = 3;

    private Coupling() {}

    /** Связь через границу: концы, вид, направление, сосед и одно место в коде. */
    record Link(String from, String to, String kind, boolean inward, String neighbor, String at) {

        String key() {
            return String.join("\u0001", from, to, kind);
        }
    }

    /** {@code coupling --piece P (--before MAP --after MAP | --what-if --map MAP) --config cutter.yaml --out-dir DIR [--boundary FILE]}. */
    static void run(Map<String, String> options) throws IOException {
        Path configFile = Path.of(need(options, "config"));
        CutterConfig config = CutterConfig.read(configFile);
        String piece = need(options, "piece");
        String full = piece.startsWith(config.rootPackage() + ".") ? piece : config.rootPackage() + "." + piece;
        Path boundaryFile = options.containsKey("boundary") ? Path.of(options.get("boundary")) : findBoundary(configFile, config, full);
        Boundary boundary = boundaryFile == null ? new Boundary("draft", full, Set.of(), Set.of()) : Boundary.read(boundaryFile);
        Set<String> iface = interfacePackages(boundaryFile, full);
        JsonNode report;
        if (options.containsKey("what-if")) {
            report = whatIf(MapFile.read(Path.of(need(options, "map"))), boundary, iface, config);
        } else {
            report = beforeAfter(MapFile.read(Path.of(need(options, "before"))), MapFile.read(Path.of(need(options, "after"))), boundary, iface,
                    config);
        }
        Path outDir = Path.of(need(options, "out-dir"));
        Files.createDirectories(outDir);
        Files.writeString(outDir.resolve("coupling.json"), toJson(report));
        Files.writeString(outDir.resolve("coupling.md"), CouplingView.markdown(report));
        System.out.println("coupling: written to " + outDir);
    }

    private static String need(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("coupling needs --" + name);
        }
        return value;
    }

    private static Path findBoundary(Path configFile, CutterConfig config, String piece) throws IOException {
        if (!config.raw().hasNonNull("boundaries_dir")) {
            return null;
        }
        Path dir = configFile.toAbsolutePath().getParent().resolve(config.raw().path("boundaries_dir").asText());
        if (!Files.isDirectory(dir)) {
            return null;
        }
        List<Path> files;
        try (Stream<Path> list = Files.list(dir)) {
            files = list.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
        }
        for (Path file : files) {
            if (Boundary.read(file).piece().equals(piece)) {
                return file;
            }
        }
        return null;
    }

    /** Пакеты интерфейса из поля {@code interface_packages}; имя без корня куска — относительно куска. */
    static Set<String> interfacePackages(Path boundaryFile, String piece) throws IOException {
        Set<String> result = new TreeSet<>();
        if (boundaryFile != null) {
            JsonNode list = new ObjectMapper(new YAMLFactory()).readTree(boundaryFile.toFile()).path("interface_packages");
            list.forEach(p -> result.add(p.asText().startsWith(piece) ? p.asText() : piece + "." + p.asText()));
        }
        if (result.isEmpty()) {
            result.add(piece + ".api");
        }
        return result;
    }

    public static JsonNode beforeAfter(MapFile before, MapFile after, Boundary boundary, Set<String> iface, CutterConfig config) {
        Pieces pieces = pieces(before, after, config);
        List<Link> was = links(before, boundary, pieces);
        List<Link> now = links(after, boundary, pieces);
        List<Link> remaining = now.stream().filter(l -> l.inward() && !intoInterface(l, iface)).toList();
        return report("before_after", before, after, boundary, iface, was, now, remaining, shared(before, pieces, config, boundary));
    }

    public static JsonNode whatIf(MapFile map, Boundary boundary, Set<String> iface, CutterConfig config) {
        Pieces pieces = pieces(map, map, config);
        List<Link> was = links(map, boundary, pieces);
        List<Link> now = was.stream().filter(l -> !l.inward() || intoInterface(l, iface)).toList();
        List<Link> toBreak = was.stream().filter(l -> l.inward() && !intoInterface(l, iface)).toList();
        return report("what_if", map, map, boundary, iface, was, now, toBreak, shared(map, pieces, config, boundary));
    }

    static boolean intoInterface(Link link, Set<String> iface) {
        String to = link.to();
        if (to.startsWith("rest:")) {
            return true;
        }
        if (!to.startsWith("class:") && !to.startsWith("typed_command:")) {
            return false;
        }
        String rest = to.substring(to.indexOf(':') + 1);
        return iface.stream().anyMatch(p -> rest.startsWith(p + "."));
    }

    private static Pieces pieces(MapFile a, MapFile b, CutterConfig config) {
        Set<String> packages = new TreeSet<>();
        Stream.concat(a.nodes().keySet().stream(), b.nodes().keySet().stream()).filter(id -> id.startsWith("class:"))
                .forEach(id -> packages.add(packageOf(id)));
        return new Pieces(config, packages);
    }

    private static String packageOf(String classId) {
        String name = classId.substring(classId.indexOf(':') + 1);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(0, dot);
    }

    static String neighbor(String nodeId, Pieces pieces) {
        if (nodeId.startsWith("class:") || nodeId.startsWith("typed_command:")) {
            return pieces.ofPackage(packageOf(nodeId));
        }
        if (nodeId.startsWith("table:")) {
            return "(таблицы)";
        }
        if (nodeId.startsWith("command:")) {
            return "(команды)";
        }
        return "(" + nodeId.substring(0, nodeId.indexOf(':')) + ")";
    }

    /** Связи через границу, которые судит правило; одна на концы и вид, место — раннее по пути и строке. */
    static List<Link> links(MapFile map, Boundary boundary, Pieces pieces) {
        Map<String, Link> found = new TreeMap<>();
        for (CodeMap.Edge e : map.edges()) {
            if (!BoundaryDiff.ruled(e) || !boundary.crosses(e)) {
                continue;
            }
            boolean inward = boundary.inside(e.to()).orElse(false);
            Link link = new Link(e.from(), e.to(), e.kind(), inward, neighbor(inward ? e.from() : e.to(), pieces), e.path() + ":" + e.line());
            found.merge(link.key(), link, (x, y) -> x.at().compareTo(y.at()) <= 0 ? x : y);
        }
        return List.copyOf(found.values());
    }

    /**
     * Общие куски: от них зависят ({@code depends_on}) не меньше половины кусков карты и не меньше {@value #SHARED_MIN}. То же
     * правило, что в {@code pieces.md}, но по всем кускам карты, а не по первым кандидатам рейтинга.
     */
    static Set<String> shared(MapFile map, Pieces pieces, CutterConfig config, Boundary boundary) {
        Map<String, Set<String>> users = new TreeMap<>();
        Set<String> all = new TreeSet<>();
        for (CodeMap.Edge e : map.edges()) {
            if (!e.kind().equals("depends_on") || !e.from().startsWith("class:") || !e.to().startsWith("class:")) {
                continue;
            }
            String from = neighbor(e.from(), pieces);
            String to = neighbor(e.to(), pieces);
            all.add(from);
            all.add(to);
            if (!from.equals(to)) {
                users.computeIfAbsent(to, k -> new TreeSet<>()).add(from);
            }
        }
        String own = neighbor("class:" + boundary.piece() + ".X", pieces);
        int min = Math.max(SHARED_MIN, (all.size() + 1) / 2);
        Set<String> result = new TreeSet<>();
        users.forEach((p, u) -> {
            if (u.size() >= min && !p.equals(own)) {
                result.add(p);
            }
        });
        return result;
    }

    private static JsonNode report(String mode, MapFile before, MapFile after, Boundary boundary, Set<String> iface, List<Link> was,
            List<Link> now, List<Link> toBreak, Set<String> shared) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", 1);
        root.put("mode", mode);
        root.put("piece", boundary.piece());
        root.put("before_commit", before.commit());
        root.put("after_commit", after.commit());
        root.put("boundary_status", boundary.status());
        root.put("interface_packages", List.copyOf(iface));
        root.put("shared_pieces", List.copyOf(shared));
        root.put("before", state(was));
        root.put("after", state(now));
        Set<String> nowKeys = new TreeSet<>();
        now.forEach(l -> nowKeys.add(l.key()));
        Set<String> wasKeys = new TreeSet<>();
        was.forEach(l -> wasKeys.add(l.key()));
        root.put("disappeared", was.stream().filter(l -> !nowKeys.contains(l.key())).map(Coupling::linkJson).toList());
        root.put("appeared", now.stream().filter(l -> !wasKeys.contains(l.key())).map(Coupling::linkJson).toList());
        List<Link> sorted = new ArrayList<>(toBreak);
        Map<String, Integer> perNeighbor = new TreeMap<>();
        toBreak.forEach(l -> perNeighbor.merge(l.neighbor(), 1, Integer::sum));
        sorted.sort(Comparator.<Link>comparingInt(l -> -perNeighbor.get(l.neighbor())).thenComparing(Link::neighbor).thenComparing(Link::kind)
                .thenComparing(Link::key));
        root.put("to_break_count", sorted.size());
        root.put("to_break", sorted.stream().map(Coupling::linkJson).toList());
        return new ObjectMapper().valueToTree(root);
    }

    private static Map<String, Object> linkJson(Link l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("neighbor", l.neighbor());
        m.put("kind", l.kind());
        m.put("direction", l.inward() ? "in" : "out");
        m.put("from", l.from());
        m.put("to", l.to());
        m.put("at", l.at());
        return m;
    }

    private static Map<String, Object> state(List<Link> links) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("links", links.size());
        m.put("inward", (int) links.stream().filter(Link::inward).count());
        m.put("outward", (int) links.stream().filter(l -> !l.inward()).count());
        Set<String> neighbors = new TreeSet<>();
        links.forEach(l -> neighbors.add(l.neighbor()));
        m.put("neighbors_count", neighbors.size());
        m.put("foreign_writes", (int) links.stream().filter(l -> l.inward() && l.to().startsWith("table:") && WRITE_KINDS.contains(l.kind())).count());
        Set<String> readTables = new TreeSet<>();
        links.stream().filter(l -> l.inward() && l.kind().equals("sql_read") && l.to().startsWith("table:")).forEach(l -> readTables.add(l.to()));
        m.put("tables_read_by_others", readTables.size());
        m.put("commands_across", (int) links.stream().filter(l -> COMMAND_KINDS.contains(l.kind())).count());
        Map<String, Map<String, Integer>> byKind = new TreeMap<>();
        Map<String, Map<String, Integer>> byNeighbor = new TreeMap<>();
        for (Link l : links) {
            byKind.computeIfAbsent(l.kind(), k -> inOut()).merge(l.inward() ? "in" : "out", 1, Integer::sum);
            byNeighbor.computeIfAbsent(l.neighbor(), k -> inOut()).merge(l.inward() ? "in" : "out", 1, Integer::sum);
        }
        m.put("by_kind", byKind);
        m.put("by_neighbor", byNeighbor);
        return m;
    }

    private static Map<String, Integer> inOut() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("in", 0);
        m.put("out", 0);
        return m;
    }

    static String toJson(JsonNode report) {
        try {
            return new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(report) + "\n";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Set<String> keys(JsonNode object) {
        Set<String> result = new LinkedHashSet<>();
        object.fieldNames().forEachRemaining(result::add);
        return result;
    }
}
