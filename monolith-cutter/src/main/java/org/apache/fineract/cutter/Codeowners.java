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
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Раздел CODEOWNERS из файлов границ (срез 8, T8.1). Для каждого файла границы — каталоги пакета куска во всех модулях
 * ({@code <модуль>/src/main/java/<пакет>} и {@code <модуль>/src/test/java/<пакет>}) → владельцы из поля {@code owners}.
 * Раздел стоит между строками {@link #BEGIN} и {@link #END}; остальной файл не меняется.
 *
 * <pre>
 * codeowners --config cutter.yaml --repo DIR --codeowners FILE [--write]
 * </pre>
 *
 * Без {@code --write} печатает файл, каким он станет; с {@code --write} записывает его.
 */
public final class Codeowners {

    public static final String BEGIN = "# cutter:begin";
    public static final String END = "# cutter:end";
    private static final Set<String> SKIP_DIRS = Set.of("build", ".git", ".gradle", "node_modules", "out", "bin");

    private Codeowners() {}

    /** Кусок с владельцами: пакет и список владельцев. */
    public record Owned(String piece, List<String> owners) {}

    public static int run(Map<String, String> options) throws IOException {
        Path config = Path.of(required(options, "config"));
        Path repo = Path.of(required(options, "repo"));
        Path file = Path.of(required(options, "codeowners"));
        String existing = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        String result = apply(existing, section(repo, pieces(config)));
        if (options.containsKey("write")) {
            Files.writeString(file, result, StandardCharsets.UTF_8);
            System.out.println("written " + file);
        } else {
            System.out.print(result);
        }
        return 0;
    }

    /** Все файлы границ из {@code boundaries_dir} конфигурации (черновики тоже), по имени файла. */
    public static List<Owned> pieces(Path config) throws IOException {
        JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(config.toFile());
        if (root == null || !root.hasNonNull("boundaries_dir")) {
            throw new IOException("config needs boundaries_dir: " + config);
        }
        Path dir = config.toAbsolutePath().getParent().resolve(root.path("boundaries_dir").asText());
        List<Path> files;
        try (Stream<Path> list = Files.list(dir)) {
            files = list.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
        }
        List<Owned> result = new ArrayList<>();
        for (Path f : files) {
            result.add(new Owned(Boundary.read(f).piece(), Boundary.owners(f)));
        }
        return result;
    }

    /** Каталоги пакета куска во всех модулях, относительно корня, через {@code /}, по порядку. */
    public static List<String> directories(Path repo, String piece) throws IOException {
        String pkg = piece.replace('.', '/');
        Set<String> result = new TreeSet<>();
        Path root = repo.toAbsolutePath().normalize();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                if (!dir.equals(root) && (SKIP_DIRS.contains(name) || root.relativize(dir).toString().equals("monolith-cutter"))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (name.equals("src")) {
                    for (String kind : List.of("main", "test")) {
                        Path candidate = dir.resolve(kind).resolve("java").resolve(pkg);
                        if (Files.isDirectory(candidate)) {
                            result.add(root.relativize(candidate).toString().replace('\\', '/'));
                        }
                    }
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return List.copyOf(result);
    }

    /** Раздел целиком, от {@link #BEGIN} до {@link #END}, с переводом строки в конце. */
    public static String section(Path repo, List<Owned> pieces) throws IOException {
        StringBuilder out = new StringBuilder(BEGIN).append('\n');
        out.append("# Generated by monolith-cutter `codeowners` from boundary files. Do not edit by hand.\n");
        for (Owned owned : pieces) {
            out.append("# piece ").append(owned.piece()).append('\n');
            for (String dir : directories(repo, owned.piece())) {
                out.append('/').append(dir).append("/ ").append(String.join(" ", owned.owners())).append('\n');
            }
        }
        return out.append(END).append('\n').toString();
    }

    /** Заменяет раздел в тексте файла; раздела нет — дописывает в конец. Остальной текст не меняется. */
    public static String apply(String existing, String section) {
        int begin = lineStart(existing, BEGIN);
        int end = begin < 0 ? -1 : lineStart(existing.substring(begin), END);
        if (begin < 0 || end < 0) {
            String prefix = existing.isEmpty() || existing.endsWith("\n") ? existing : existing + "\n";
            return prefix + section;
        }
        int endLine = begin + end;
        int afterEnd = existing.indexOf('\n', endLine);
        String rest = afterEnd < 0 ? "" : existing.substring(afterEnd + 1);
        return existing.substring(0, begin) + section + rest;
    }

    private static int lineStart(String text, String line) {
        int from = 0;
        while (true) {
            int at = text.indexOf(line, from);
            if (at < 0) {
                return -1;
            }
            int lineEnd = text.indexOf('\n', at);
            String whole = text.substring(at, lineEnd < 0 ? text.length() : lineEnd).stripTrailing();
            if ((at == 0 || text.charAt(at - 1) == '\n') && whole.equals(line)) {
                return at;
            }
            from = at + 1;
        }
    }

    /**
     * Проверка раздела (п. 2 среза): java-файлы куска, не покрытые ни одной строкой раздела, и строки шире пакета
     * куска. Пусто — раздел верен.
     */
    public static List<String> problems(Path repo, String piece, String section) throws IOException {
        String pkg = piece.replace('.', '/');
        List<String> prefixes = new ArrayList<>();
        List<String> result = new ArrayList<>();
        for (String line : section.split("\n")) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String path = line.split("\\s+")[0];
            if (path.endsWith("/" + pkg + "/")) {
                prefixes.add(path.substring(1));
            } else {
                result.add("line wider than piece package: " + line);
            }
        }
        for (String dir : directories(repo, piece)) {
            try (Stream<Path> files = Files.walk(repo.resolve(dir))) {
                for (Path f : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                    String rel = repo.toAbsolutePath().normalize().relativize(f.toAbsolutePath().normalize()).toString().replace('\\', '/');
                    if (prefixes.stream().noneMatch(rel::startsWith)) {
                        result.add("not covered: " + rel);
                    }
                }
            }
        }
        return result;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("missing --" + name);
        }
        return value;
    }
}
