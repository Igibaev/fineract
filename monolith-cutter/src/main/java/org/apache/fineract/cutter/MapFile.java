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
import java.util.TreeMap;

/** Карта, прочитанная из файла {@code map.json}: то, что пишет {@link CodeMap#toJson()}. */
public record MapFile(String piece, String commit, Map<String, CodeMap.Node> nodes, List<CodeMap.Edge> edges) {

    public static MapFile read(Path file) throws IOException {
        JsonNode root = new ObjectMapper().readTree(file.toFile());
        if (root == null || root.path("schema").asInt() != 1) {
            throw new IOException("not a map file of schema 1: " + file);
        }
        Map<String, CodeMap.Node> nodes = new TreeMap<>();
        for (JsonNode n : root.path("nodes")) {
            nodes.put(n.path("id").asText(),
                    new CodeMap.Node(n.path("id").asText(), n.path("kind").asText(), n.path("in_piece").asBoolean(),
                            n.path("model_visible").asBoolean(), strings(n.path("attrs"))));
        }
        List<CodeMap.Edge> edges = new ArrayList<>();
        for (JsonNode e : root.path("edges")) {
            String at = e.path("at").asText();
            int colon = at.lastIndexOf(':');
            edges.add(new CodeMap.Edge(e.path("from").asText(), e.path("to").asText(), e.path("kind").asText(),
                    CodeMap.Origin.valueOf(e.path("origin").asText().toUpperCase(java.util.Locale.ROOT)), at.substring(0, colon),
                    Integer.parseInt(at.substring(colon + 1)), strings(e.path("attrs"))));
        }
        return new MapFile(root.path("piece").asText(), root.path("commit").asText(), nodes, List.copyOf(edges));
    }

    private static Map<String, String> strings(JsonNode object) {
        Map<String, String> result = new TreeMap<>();
        object.fields().forEachRemaining(f -> result.put(f.getKey(), f.getValue().asText()));
        return result;
    }

    /** Узел, который карта отнесла к куску. Узла нет в карте — не в куске. */
    public boolean inPiece(String id) {
        CodeMap.Node node = nodes.get(id);
        return node != null && node.inPiece();
    }

    public List<CodeMap.Node> nodesOfKind(String kind, boolean inPiece) {
        return nodes.values().stream().filter(n -> n.kind().equals(kind) && n.inPiece() == inPiece).toList();
    }
}
