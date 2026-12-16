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
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Граница куска из файла решения: пакет, таблицы и сущности команд. Пока {@code status: draft}, правило работает только
 * как отчёт; утверждает границу владелец.
 */
public record Boundary(String status, String piece, Set<String> tables, Set<String> commandEntities) {

    private static final Set<String> STATUSES = Set.of("draft", "approved");

    public static Boundary read(Path file) throws IOException {
        JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(file.toFile());
        if (root == null || !root.isObject()) {
            throw new IOException("boundary file is not a YAML mapping: " + file);
        }
        String status = root.path("status").asText("");
        String piece = root.path("piece").asText("");
        if (!STATUSES.contains(status) || piece.isBlank()) {
            throw new IOException("boundary file needs status (draft|approved) and piece: " + file);
        }
        return new Boundary(status, piece, strings(root, "tables", file), strings(root, "command_entities", file));
    }

    /** Владельцы кода куска: необязательное поле {@code owners} файла границы (список), по умолчанию {@code @Igibaev}. */
    public static List<String> owners(Path file) throws IOException {
        JsonNode list = new ObjectMapper(new YAMLFactory()).readTree(file.toFile()).path("owners");
        if (list.isMissingNode() || list.isNull()) {
            return List.of("@Igibaev");
        }
        if (!list.isArray() || list.isEmpty()) {
            throw new IOException("boundary file: owners must be a non-empty list: " + file);
        }
        List<String> result = new ArrayList<>();
        list.forEach(item -> result.add(item.asText()));
        return List.copyOf(result);
    }

    private static Set<String> strings(JsonNode root, String field, Path file) throws IOException {
        JsonNode list = root.path(field);
        if (!list.isArray()) {
            throw new IOException("boundary file needs a list '" + field + "': " + file);
        }
        Set<String> result = new TreeSet<>();
        for (JsonNode item : list) {
            result.add(item.asText());
        }
        return result;
    }

    /** Внутри ли границы узел карты. Модули граница не описывает: для них пусто. */
    public java.util.Optional<Boolean> inside(String nodeId) {
        int colon = nodeId.indexOf(':');
        String kind = nodeId.substring(0, colon);
        String rest = nodeId.substring(colon + 1);
        return switch (kind) {
            case "class", "typed_command" -> java.util.Optional.of(rest.startsWith(piece + "."));
            case "table" -> java.util.Optional.of(tables.contains(rest));
            case "command" -> java.util.Optional.of(commandEntities.contains(rest.substring(0, rest.indexOf(':'))));
            case "rest" -> java.util.Optional.of(true);
            default -> java.util.Optional.empty();
        };
    }

    /** Связь пересекает границу: оба конца описаны границей и лежат по разные стороны. */
    public boolean crosses(CodeMap.Edge edge) {
        var from = inside(edge.from());
        var to = inside(edge.to());
        return from.isPresent() && to.isPresent() && !from.get().equals(to.get());
    }

    /** Расхождения списка таблиц и сущностей команд с картой: что есть в одном и нет в другом. */
    public List<String> mismatches(MapFile map) {
        Set<String> mapTables = new TreeSet<>();
        map.nodesOfKind("table", true).forEach(n -> mapTables.add(n.id().substring("table:".length())));
        Set<String> mapEntities = new TreeSet<>();
        map.nodesOfKind("command", true).forEach(n -> mapEntities.add(n.attrs().get("entity")));
        List<String> result = new ArrayList<>();
        difference("table in map, not in boundary", mapTables, tables, result);
        difference("table in boundary, not in map", tables, mapTables, result);
        difference("command entity in map, not in boundary", mapEntities, commandEntities, result);
        difference("command entity in boundary, not in map", commandEntities, mapEntities, result);
        if (!piece.equals(map.piece())) {
            result.add("piece differs: boundary " + piece + ", map " + map.piece());
        }
        return result;
    }

    private static void difference(String label, Set<String> left, Set<String> right, List<String> out) {
        left.stream().filter(x -> !right.contains(x)).forEach(x -> out.add(label + ": " + x));
    }
}
