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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Конфигурация системы из {@code cutter.yaml}: корневой пакет и глубина деления на куски, исключённые модули, скрытые
 * пакеты и каталог файлов границ. Утверждённые границы ({@code status: approved}) читаются отсюда же.
 */
public record CutterConfig(String rootPackage, int pieceDepth, List<String> excludeModules, List<String> hiddenPackages,
        List<Boundary> approvedBoundaries, JsonNode raw) {

    public static CutterConfig read(Path file) throws IOException {
        JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(file.toFile());
        if (root == null || !root.isObject()) {
            throw new IOException("config is not a YAML mapping: " + file);
        }
        String rootPackage = root.path("root_package").asText("");
        int depth = root.path("piece_depth").asInt(0);
        if (rootPackage.isBlank() || depth < 1) {
            throw new IOException("config needs root_package and piece_depth >= 1: " + file);
        }
        List<Boundary> approved = new ArrayList<>();
        if (root.hasNonNull("boundaries_dir")) {
            Path dir = file.toAbsolutePath().getParent().resolve(root.path("boundaries_dir").asText());
            List<Path> files;
            try (Stream<Path> list = Files.list(dir)) {
                files = list.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
            }
            for (Path boundaryFile : files) {
                Boundary boundary = Boundary.read(boundaryFile);
                if (boundary.status().equals("approved")) {
                    approved.add(boundary);
                }
            }
        }
        return new CutterConfig(rootPackage, depth, strings(root, "exclude_modules", file), strings(root, "hidden_packages", file),
                List.copyOf(approved), root);
    }

    private static List<String> strings(JsonNode root, String field, Path file) throws IOException {
        JsonNode list = root.path(field);
        if (!list.isArray()) {
            throw new IOException("config needs a list '" + field + "' (may be empty): " + file);
        }
        List<String> result = new ArrayList<>();
        list.forEach(item -> result.add(item.asText()));
        return List.copyOf(result);
    }

    /**
     * Переключатель ворот проверки границ в PR ({@code pr_check.blocking}). {@code false} — режим ступени 2: итог
     * {@code neutral}. Значения нет — ошибка: ворота не включаются и не выключаются молча.
     */
    public boolean prCheckBlocking() {
        JsonNode value = raw.path("pr_check").path("blocking");
        if (!value.isBoolean()) {
            throw new IllegalArgumentException("cutter.yaml: pr_check.blocking must be true or false");
        }
        return value.asBoolean();
    }

    /** Число из раздела конфигурации; нет значения — ошибка, а не тихое значение по умолчанию. */
    public double number(String section, String name) {
        JsonNode value = raw.path(section).path(name);
        if (!value.isNumber()) {
            throw new IllegalArgumentException("cutter.yaml: no number " + section + "." + name);
        }
        return value.asDouble();
    }
}
