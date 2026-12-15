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

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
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
 * map            --repo DIR --piece PACKAGE --commit SHA --out FILE
 * stage0         --repo DIR --piece PACKAGE --commit SHA --golden FILE --out-dir DIR
 * rate           --map FILE --repo DIR --out-dir DIR
 * boundary-diff  --base MAP --head MAP --boundary FILE --out FILE.md
 * slice2         --repo DIR --piece PACKAGE --service NAME --commit SHA --boundary FILE --out-dir DIR
 * </pre>
 *
 * {@code slice2} проводит кусок через карту, рейтинг и отчёт о границе.
 *
 * {@code stage0} строит карту дважды, требует побайтного совпадения и сверяет её с эталоном. Код выхода: 0 — команда
 * выполнена, 1 — карта не повторилась, 2 — ошибка запуска. Расхождения с эталоном код выхода не меняют: на ступени 0
 * они и есть результат.
 */
public final class Main {

    private Main() {}

    public static void main(String[] args) throws IOException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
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
            case "rate" -> rate(MapFile.read(Path.of(required(options, "map"))), Path.of(required(options, "repo")),
                    Path.of(required(options, "out-dir")));
            case "boundary-diff" -> write(Path.of(required(options, "out")), BoundaryDiff.report(MapFile.read(Path.of(required(options, "base"))),
                    MapFile.read(Path.of(required(options, "head"))), Boundary.read(Path.of(required(options, "boundary")))));
            case "slice2" -> slice2(options);
            default -> usage();
        }
    }

    private static Rating rate(MapFile map, Path repo, Path outDir) throws IOException {
        Rating rating;
        try {
            rating = Rating.of(map, repo);
        } catch (IOException e) {
            fail(e.getMessage());
            throw e;
        }
        write(outDir.resolve("rating.json"), rating.toJson());
        write(outDir.resolve("rating.md"), rating.toMarkdown());
        return rating;
    }

    private static void slice2(Map<String, String> options) throws IOException {
        Path repo = Path.of(required(options, "repo"));
        Path outDir = Path.of(required(options, "out-dir")).resolve(required(options, "service"));
        CodeMap built = MapBuilder.build(repo, required(options, "piece"), required(options, "commit"));
        write(outDir.resolve("map.json"), built.toJson());
        MapFile map = MapFile.read(outDir.resolve("map.json"));
        System.out.println("map: " + map.nodes().size() + " nodes, " + map.edges().size() + " edges");
        Rating rating = rate(map, repo, outDir);
        System.out.println("rating: load rest_endpoints=" + rating.value("load", "rest_endpoints") + " tables=" + rating.value("load", "tables")
                + "; changes commits=" + rating.value("change_frequency", "commits") + " authors=" + rating.value("change_frequency", "authors"));
        Boundary boundary = Boundary.read(Path.of(required(options, "boundary")));
        write(outDir.resolve("boundary-report.md"), BoundaryDiff.report(map, map, boundary));
        System.out.println("boundary crossings by kind: " + BoundaryDiff.crossingsByKind(map, boundary));
        List<String> mismatches = boundary.mismatches(map);
        if (!BoundaryDiff.newCrossings(map, map, boundary).isEmpty() || !mismatches.isEmpty()) {
            mismatches.forEach(m -> System.err.println("  " + m));
            System.err.println("FAIL: boundary file does not match the map, or a map differs from itself");
            System.exit(1);
        }
        System.out.println("PASS: map, rating and boundary report written to " + outDir + "");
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
        int i = args.length > 1 && args[0].equals("board") ? 2 : 1;
        while (i < args.length) {
            if (!args[i].startsWith("--")) {
                fail("expected an option, got " + args[i]);
            }
            boolean flag = i + 1 == args.length || args[i + 1].startsWith("--");
            options.put(args[i].substring(2), flag ? "" : args[i + 1]);
            i += flag ? 1 : 2;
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
        fail("usage: map|stage0|rate|boundary-diff|board|slice2, see the class comment of Main");
    }

    private static void fail(String message) {
        System.err.println("INVALID: " + message);
        System.exit(2);
    }
}
