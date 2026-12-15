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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Командная строка системы.
 *
 * <pre>
 * map     --repo DIR --piece PACKAGE --commit SHA --out FILE
 * stage0  --repo DIR --piece PACKAGE --commit SHA --golden FILE --out-dir DIR
 * </pre>
 *
 * {@code stage0} строит карту дважды, требует побайтного совпадения и сверяет её с эталоном. Код выхода: 0 — команда
 * выполнена, 1 — карта не повторилась, 2 — ошибка запуска. Расхождения с эталоном код выхода не меняют: на ступени 0
 * они и есть результат.
 */
public final class Main {

    private Main() {}

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            usage();
            return;
        }
        Map<String, String> options = options(args);
        switch (args[0]) {
            case "map" -> {
                CodeMap map = MapBuilder.build(Path.of(required(options, "repo")), required(options, "piece"), required(options, "commit"));
                write(Path.of(required(options, "out")), map.toJson());
            }
            case "stage0" -> stage0(options);
            default -> usage();
        }
    }

    private static void stage0(Map<String, String> options) throws IOException {
        Path repo = Path.of(required(options, "repo"));
        String piece = required(options, "piece");
        String commit = required(options, "commit");
        Path outDir = Path.of(required(options, "out-dir"));

        CodeMap first = MapBuilder.build(repo, piece, commit);
        String firstJson = first.toJson();
        String secondJson = MapBuilder.build(repo, piece, commit).toJson();
        write(outDir.resolve("map.json"), firstJson);
        if (!firstJson.equals(secondJson)) {
            write(outDir.resolve("map-second-run.json"), secondJson);
            System.err.println("FAIL: two builds on the same commit differ, see " + outDir);
            System.exit(1);
        }
        System.out.println("PASS: two builds on commit " + commit + " are byte-identical (" + firstJson.length() + " chars)");

        List<GoldenComparison.Result> results = new GoldenComparison(first).compare(Path.of(required(options, "golden")));
        write(outDir.resolve("golden-comparison.md"), GoldenComparison.report(results, first, commit));
        long found = results.stream().filter(r -> r.status() == GoldenComparison.Status.FOUND).count();
        System.out.println("golden facts: " + results.size() + ", found: " + found + ", other: " + (results.size() - found));
        results.stream().filter(r -> r.status() != GoldenComparison.Status.FOUND)
                .forEach(r -> System.out.println("  " + r.status() + " " + r.id() + " " + r.kind() + " " + r.subject() + " -> " + r.object()));
        System.out.println("parse problems reported by the map: " + first.problems().size());
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) {
                fail("expected an option, got " + args[i]);
            }
            options.put(args[i].substring(2), args[i + 1]);
        }
        return options;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            fail("missing --" + name);
        }
        return value;
    }

    private static void write(Path file, String content) throws IOException {
        if (file.toAbsolutePath().getParent() != null) {
            Files.createDirectories(file.toAbsolutePath().getParent());
        }
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void usage() {
        fail("usage: map|stage0 --repo DIR --piece PACKAGE --commit SHA [--out FILE | --golden FILE --out-dir DIR]");
    }

    private static void fail(String message) {
        System.err.println("INVALID: " + message);
        System.exit(2);
    }
}
