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

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.StringWriter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Карта куска монолита: узлы, связи и проблемы разбора. Сериализация детерминирована: порядок узлов и связей
 * определяется только их содержимым, в файле нет времени и абсолютных путей.
 */
public final class CodeMap {

    /** Происхождение связи: видна в коде или только подозревается (SQL из строк). */
    public enum Origin {
        CODE, SUSPECTED, HISTORY;

        String json() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public record Node(String id, String kind, boolean inPiece, boolean modelVisible, Map<String, String> attrs) {}

    public record Edge(String from, String to, String kind, Origin origin, String path, int line, Map<String, String> attrs) {}

    private final String piece;
    private final String commit;
    private final Map<String, Node> nodes = new TreeMap<>();
    private final Map<String, Edge> edges = new TreeMap<>();
    private final Set<String> problems = new TreeSet<>();
    private final Map<String, String> notBuilt = new TreeMap<>();

    public CodeMap(String piece, String commit) {
        this.piece = piece;
        this.commit = commit;
    }

    public String piece() {
        return piece;
    }

    public void node(String id, String kind, boolean inPiece, Map<String, String> attrs) {
        Node old = nodes.get(id);
        Map<String, String> merged = new TreeMap<>();
        if (old != null) {
            merged.putAll(old.attrs());
        }
        merged.putAll(attrs);
        nodes.put(id, new Node(id, kind, inPiece || (old != null && old.inPiece()), old == null || old.modelVisible(), merged));
    }

    /** Помечает узел невидимым для модели-архитектора (скрытый пакет). */
    public void hide(String id) {
        Node old = nodes.get(id);
        if (old != null) {
            nodes.put(id, new Node(old.id(), old.kind(), old.inPiece(), false, old.attrs()));
        }
    }

    /** Снимает пункт «не построено», когда построитель это построил. */
    public void built(String what) {
        notBuilt.remove(what);
    }

    public boolean hasNode(String id) {
        return nodes.containsKey(id);
    }

    /** Добавляет связь; из одинаковых (from, to, kind, origin) остаётся та, чьё доказательство раньше по пути и строке. */
    public void edge(String from, String to, String kind, Origin origin, String path, int line, Map<String, String> attrs) {
        String key = String.join("\u0001", from, to, kind, origin.json());
        Edge candidate = new Edge(from, to, kind, origin, path, line, new TreeMap<>(attrs));
        Edge old = edges.get(key);
        if (old == null || EVIDENCE_ORDER.compare(candidate, old) < 0) {
            edges.put(key, candidate);
        }
    }

    private static final Comparator<Edge> EVIDENCE_ORDER = Comparator.comparing(Edge::path).thenComparingInt(Edge::line);

    public void problem(String text) {
        problems.add(text);
    }

    public void notBuilt(String what, String why) {
        notBuilt.put(what, why);
    }

    public List<Node> nodes() {
        return List.copyOf(nodes.values());
    }

    public List<Edge> edges() {
        return List.copyOf(edges.values());
    }

    public List<String> problems() {
        return List.copyOf(problems);
    }

    public String toJson() {
        try {
            StringWriter out = new StringWriter();
            ObjectMapper mapper = new ObjectMapper();
            DefaultPrettyPrinter printer = new DefaultPrettyPrinter();
            printer.indentArraysWith(new DefaultIndenter(" ", "\n"));
            printer.indentObjectsWith(new DefaultIndenter(" ", "\n"));
            try (JsonGenerator g = mapper.getFactory().createGenerator(out)) {
                g.setPrettyPrinter(printer);
                g.writeStartObject();
                g.writeNumberField("schema", 1);
                g.writeStringField("piece", piece);
                g.writeStringField("commit", commit);
                g.writeObjectFieldStart("counts");
                for (Map.Entry<String, Integer> e : counts().entrySet()) {
                    g.writeNumberField(e.getKey(), e.getValue());
                }
                g.writeEndObject();
                g.writeObjectFieldStart("not_built");
                for (Map.Entry<String, String> e : notBuilt.entrySet()) {
                    g.writeStringField(e.getKey(), e.getValue());
                }
                g.writeEndObject();
                g.writeArrayFieldStart("problems");
                for (String p : problems()) {
                    g.writeString(p);
                }
                g.writeEndArray();
                g.writeArrayFieldStart("nodes");
                for (Node n : nodes.values()) {
                    g.writeRawValue(compact(mapper, nodeJson(n)));
                }
                g.writeEndArray();
                g.writeArrayFieldStart("edges");
                for (Edge e : edges.values()) {
                    g.writeRawValue(compact(mapper, edgeJson(e)));
                }
                g.writeEndArray();
                g.writeEndObject();
            }
            return out + "\n";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Integer> counts() {
        Map<String, Integer> counts = new TreeMap<>();
        for (Node n : nodes.values()) {
            counts.merge("node." + n.kind(), 1, Integer::sum);
        }
        for (Edge e : edges.values()) {
            counts.merge("edge." + e.kind() + "." + e.origin().json(), 1, Integer::sum);
        }
        counts.put("problems", problems.size());
        return counts;
    }

    private static String compact(ObjectMapper mapper, Map<String, Object> value) throws IOException {
        return mapper.writeValueAsString(value);
    }

    private static Map<String, Object> nodeJson(Node n) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("id", n.id());
        m.put("kind", n.kind());
        m.put("in_piece", n.inPiece());
        m.put("model_visible", n.modelVisible());
        if (!n.attrs().isEmpty()) {
            m.put("attrs", n.attrs());
        }
        return m;
    }

    private static Map<String, Object> edgeJson(Edge e) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("from", e.from());
        m.put("to", e.to());
        m.put("kind", e.kind());
        m.put("origin", e.origin().json());
        m.put("at", e.path() + ":" + e.line());
        if (!e.attrs().isEmpty()) {
            m.put("attrs", e.attrs());
        }
        return m;
    }
}
