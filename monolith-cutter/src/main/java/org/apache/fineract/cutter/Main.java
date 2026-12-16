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
import java.util.Optional;
import java.util.UUID;

/**
 * Командная строка системы.
 *
 * <pre>
 * map            --repo DIR --piece PACKAGE --commit SHA --out FILE
 * map-whole      --repo DIR --config cutter.yaml --commit SHA --out FILE [--history]
 * measure        --repo DIR --config cutter.yaml --commit SHA --out-dir DIR [--golden-dir DIR]
 * stage0         --repo DIR --piece PACKAGE --commit SHA --golden FILE --out-dir DIR
 * rate           --map FILE --repo DIR --out-dir DIR
 * boundary-diff  --base MAP --head MAP --boundary FILE --out FILE.md
 * pr-check       --base-repo DIR --head-repo DIR --config cutter.yaml --base-sha SHA --head-sha SHA --out-dir DIR
 *                [--pr-head SHA --merge-parent SHA] [--repo OWNER/NAME]
 * pr-check       --config cutter.yaml --out-dir DIR --unavailable REASON      (кандидата нет: BLOCKED с причиной)
 * pr-publish     --out-dir DIR --repo OWNER/NAME --pr N --pr-head SHA --dry-run|--apply [--journal FILE] [--api-url URL]
 * board setup|sync --dry-run|--apply --config FILE [--rating-dir DIR --cutter-config cutter.yaml] [--summary FILE.md]
 *                [--journal FILE] [--api-url URL]
 * slice2         --repo DIR --piece PACKAGE --service NAME --commit SHA --boundary FILE --out-dir DIR
 * demo           --measure-dir DIR --out-dir DIR [--extra-dir DIR]   (страница index.html и summary.md из готовых файлов)
 * coupling       --piece P (--before MAP --after MAP | --what-if --map MAP) --config cutter.yaml --out-dir DIR [--boundary FILE]
 * replay-diff    --record DIR --replay DIR --normalize FILE --out-dir DIR   (код выхода: 0 PASS, 1 FAIL, 2 INVALID)
 * codeowners     --config cutter.yaml --repo DIR --codeowners FILE [--write]
 * card-scope     --body FILE --files FILE
 * </pre>
 *
 * {@code board} берёт токены только из окружения: {@code CUTTER_PROJECT_TOKEN} для проекта, {@code GITHUB_TOKEN} для
 * issues. {@code slice2} проводит кусок через карту, рейтинг и отчёт о границе; доска — отдельным запуском {@code board}.
 *
 * {@code pr-check} строит карты всего монолита базы и кандидата слияния кодом системы (исходники кандидата — данные),
 * пишет {@code comment.md}, {@code summary.md}, {@code result.json} и в GitHub не ходит. {@code pr-publish} публикует их:
 * комментарий и check run токеном {@code GITHUB_TOKEN}. Код выхода 0 при любом статусе проверки: итог несёт check run.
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
            case "map-whole" -> write(Path.of(required(options, "out")), MapBuilder.buildWhole(Path.of(required(options, "repo")),
                    CutterConfig.read(Path.of(required(options, "config"))), required(options, "commit"), options.containsKey("history")).toJson());
            case "measure" -> measure(options);
            case "stage0" -> stage0(options);
            case "rate" -> rate(MapFile.read(Path.of(required(options, "map"))), Path.of(required(options, "repo")),
                    Path.of(required(options, "out-dir")));
            case "boundary-diff" -> write(Path.of(required(options, "out")), BoundaryDiff.report(MapFile.read(Path.of(required(options, "base"))),
                    MapFile.read(Path.of(required(options, "head"))), Boundary.read(Path.of(required(options, "boundary")))));
            case "board" -> board(args, options);
            case "pr-check" -> prCheck(options);
            case "pr-publish" -> prPublish(options);
            case "slice2" -> slice2(options);
            case "demo" -> Demo.run(Path.of(required(options, "measure-dir")), Path.of(required(options, "out-dir")),
                    options.containsKey("extra-dir") ? Path.of(options.get("extra-dir")) : null);
            case "coupling" -> Coupling.run(options);
            case "replay-diff" -> replayDiff(options);
            case "codeowners" -> System.exit(Codeowners.run(options));
            case "card-scope" -> System.exit(CardScope.run(options));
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

    private static void board(String[] args, Map<String, String> options) throws IOException {
        String action = args.length > 1 ? args[1] : "";
        boolean apply = options.containsKey("apply");
        if (!(action.equals("setup") || action.equals("sync")) || apply == options.containsKey("dry-run")) {
            fail("usage: board setup|sync --dry-run|--apply --config FILE [--rating-dir DIR --cutter-config FILE] [--summary FILE] [--journal FILE] [--api-url URL]");
        }
        Board.Config config = Board.Config.read(Path.of(required(options, "config")));
        GitHub github = new GitHub(options.getOrDefault("api-url", "https://api.github.com"), System.getenv("CUTTER_PROJECT_TOKEN"),
                System.getenv("GITHUB_TOKEN"));
        String runId = Optional.ofNullable(System.getenv("GITHUB_RUN_ID")).orElse(UUID.randomUUID().toString());
        String actor = Optional.ofNullable(System.getenv("GITHUB_ACTOR")).orElse("local");
        Path journal = options.containsKey("journal") ? Path.of(options.get("journal")) : null;
        try {
            if (action.equals("setup")) {
                Board board = new Board(config, github, apply, journal, System.out, runId, actor);
                board.setup();
                if (board.viewsPlanned() > 0) {
                    System.out.println((apply ? "views created: " : "views planned (dry-run, nothing written): ") + board.viewsPlanned());
                }
                if (board.viewsFailed() > 0) {
                    System.out.println("views not created: " + board.viewsFailed() + " (see WARN above)");
                    if (System.getenv("GITHUB_ACTIONS") != null) {
                        System.out.println("::warning::board views not created: " + board.viewsFailed()
                                + ", create them by hand: monolith-cutter/docs/procedures/board-views.md");
                    }
                }
                System.out.println((apply ? "writes executed: " : "writes planned (dry-run, nothing written): ") + board.planned());
                return;
            }
            List<BoardPlan.Service> services = new java.util.ArrayList<>();
            for (Board.Service service : config.services()) {
                String rating = Files.readString(Path.of(required(options, "rating-dir"), service.name(), "rating.md"));
                services.add(new BoardPlan.Service(service.name(), service.title(), rating + "\n\nФайл границы: https://github.com/" + config.repo()
                        + "/blob/" + config.branch() + "/" + service.boundary() + "\n"));
            }
            CutterConfig cutter = CutterConfig.read(Path.of(required(options, "cutter-config")));
            String runUrl = System.getenv("GITHUB_RUN_ID") == null ? ""
                    : System.getenv("GITHUB_SERVER_URL") + "/" + System.getenv("GITHUB_REPOSITORY") + "/actions/runs/" + System.getenv("GITHUB_RUN_ID");
            Stuck.Rules rules = Stuck.Rules.read(cutter.raw().path("stuck"), cutter.raw().path("calendar"), runUrl);
            BoardSync sync = new BoardSync(config, github, apply, journal, System.out, runId, actor);
            sync.run(new BoardPlan.Desired(services, config.steps(), config.lookahead(), config.agentsEnabled()), rules);
            if (options.containsKey("summary")) {
                write(Path.of(options.get("summary")), String.join("\n", sync.summary()) + "\n");
            }
            System.out.println((apply ? "writes executed: " : "writes planned (dry-run, nothing written): ") + sync.writes());
        } catch (GitHub.Failure e) {
            System.err.println("FAIL: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void prCheck(Map<String, String> options) throws IOException {
        Path configFile = Path.of(required(options, "config"));
        CutterConfig config = CutterConfig.read(configFile);
        boolean blocking = config.prCheckBlocking();
        Path outDir = Path.of(required(options, "out-dir"));
        List<Boundary> boundaries = new java.util.ArrayList<>();
        try (var list = Files.list(configFile.toAbsolutePath().getParent().resolve(config.raw().path("boundaries_dir").asText()))) {
            for (Path file : list.filter(p -> p.toString().endsWith(".yaml")).sorted().toList()) {
                boundaries.add(Boundary.read(file));
            }
        }
        PrCheck.Result result;
        String prHead = options.get("pr-head");
        String mergeParent = options.get("merge-parent");
        if (options.containsKey("unavailable")) {
            result = PrCheck.blocked(required(options, "unavailable"), blocking);
        } else if (boundaries.isEmpty()) {
            result = PrCheck.invalid("в " + config.raw().path("boundaries_dir").asText() + " нет ни одного файла границы", blocking);
        } else if (prHead != null && mergeParent != null && !prHead.equals(mergeParent)) {
            result = PrCheck.invalid("кандидат слияния построен для головы " + mergeParent + ", а голова PR — " + prHead
                    + ": GitHub ещё не обновил refs/pull/N/merge, результат был бы от другого коммита", blocking);
        } else {
            String headSha = required(options, "head-sha");
            MapFile base;
            MapFile head;
            try {
                write(outDir.resolve("base-map.json"),
                        MapBuilder.buildWhole(Path.of(required(options, "base-repo")), config, required(options, "base-sha"), false).toJson());
                write(outDir.resolve("head-map.json"), MapBuilder.buildWhole(Path.of(required(options, "head-repo")), config, headSha, false).toJson());
                base = MapFile.read(outDir.resolve("base-map.json"));
                head = MapFile.read(outDir.resolve("head-map.json"));
            } catch (IOException | RuntimeException e) {
                base = null;
                head = null;
                System.err.println("map failed: " + e);
            }
            result = base == null ? PrCheck.invalid("карта не построилась (подробности в логе проверки)", blocking)
                    : PrCheck.evaluate(base, head, boundaries, blocking, new PrCheck.Links(options.getOrDefault("repo", "OWNER/NAME"), headSha));
        }
        write(outDir.resolve("comment.md"), result.comment());
        write(outDir.resolve("summary.md"), result.summary());
        write(outDir.resolve("result.json"), "{\"status\": \"" + result.status() + "\", \"conclusion\": \"" + result.conclusion()
                + "\", \"blocking\": " + blocking + "}\n");
        System.out.println("boundary check: " + result.status() + ", conclusion " + result.conclusion() + (blocking ? " (blocking)" : " (not blocking)"));
    }

    /** Публикует итог {@code pr-check} из его каталога: читает {@code result.json}, {@code comment.md}, {@code summary.md}. */
    private static void prPublish(Map<String, String> options) throws IOException {
        boolean apply = options.containsKey("apply");
        if (apply == options.containsKey("dry-run")) {
            fail("pr-publish needs exactly one of --dry-run, --apply");
        }
        Path outDir = Path.of(required(options, "out-dir"));
        com.fasterxml.jackson.databind.JsonNode saved = new com.fasterxml.jackson.databind.ObjectMapper().readTree(outDir.resolve("result.json").toFile());
        PrCheck.Result result = new PrCheck.Result(PrCheck.Status.valueOf(saved.path("status").asText()), saved.path("conclusion").asText(),
                Files.readString(outDir.resolve("comment.md")), Files.readString(outDir.resolve("summary.md")));
        GitHub github = new GitHub(options.getOrDefault("api-url", "https://api.github.com"), null, System.getenv("GITHUB_TOKEN"));
        String runId = Optional.ofNullable(System.getenv("GITHUB_RUN_ID")).orElse(UUID.randomUUID().toString());
        String actor = Optional.ofNullable(System.getenv("GITHUB_ACTOR")).orElse("local");
        Path journal = options.containsKey("journal") ? Path.of(options.get("journal")) : null;
        PrComment comment = new PrComment(github, required(options, "repo"), Integer.parseInt(required(options, "pr")),
                required(options, "pr-head"), apply, journal, runId, actor);
        try {
            comment.publish(result).forEach(a -> System.out.println((apply ? "APPLY " : "PLAN ") + a));
        } catch (GitHub.Failure e) {
            System.err.println("FAIL: " + e.getMessage());
            System.exit(1);
        }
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
        System.out.println("PASS: map, rating and boundary report written to " + outDir + "; next link: board sync --dry-run");
    }

    /**
     * Срез 3: карта всего монолита с историей, рейтинг и человекочитаемый вид одной командой. Пишет {@code map.json},
     * {@code rating.json}, {@code rating.md}, {@code pieces.md} и сверку с каждым эталоном из {@code --golden-dir}.
     */
    private static void measure(Map<String, String> options) throws IOException {
        Path repo = Path.of(required(options, "repo"));
        String commit = required(options, "commit");
        CutterConfig config = CutterConfig.read(Path.of(required(options, "config")));
        Path outDir = Path.of(required(options, "out-dir"));
        long started = System.nanoTime();
        CodeMap built;
        GitHistory.Window window;
        try {
            built = MapBuilder.buildWhole(repo, config, commit, true);
            window = GitHistory.window(repo, commit, (int) config.number("history", "window_days"));
        } catch (IOException e) {
            fail(e.getMessage());
            throw e;
        }
        write(outDir.resolve("map.json"), built.toJson());
        MapFile map = MapFile.read(outDir.resolve("map.json"));
        Map<String, Object> rating = Ranking.rate(map, window, config);
        String ratingJson = Ranking.toJson(rating);
        write(outDir.resolve("rating.json"), ratingJson);
        com.fasterxml.jackson.databind.JsonNode tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(ratingJson);
        write(outDir.resolve("rating.md"), Views.ratingMarkdown(tree));
        write(outDir.resolve("pieces.md"), Views.piecesMarkdown(tree));
        System.out.println("map: " + map.nodes().size() + " nodes, " + map.edges().size() + " edges; candidates: " + tree.path("candidates").size()
                + ", merges: " + tree.path("merges").size() + ", flat: " + tree.path("spread").path("flat").asBoolean());
        if (options.containsKey("golden-dir")) {
            List<Path> goldens;
            try (var list = Files.list(Path.of(options.get("golden-dir")))) {
                goldens = list.filter(p -> p.toString().endsWith(".json")).sorted().toList();
            }
            for (Path golden : goldens) {
                List<GoldenComparison.Result> results = new GoldenComparison(built).compare(golden);
                String name = golden.getFileName().toString().replace(".json", "");
                write(outDir.resolve("golden-" + name + ".md"), GoldenComparison.report(results, built, commit));
                Map<GoldenComparison.Status, Long> totals = new java.util.TreeMap<>();
                results.forEach(r -> totals.merge(r.status(), 1L, Long::sum));
                System.out.println("golden " + name + ": " + totals);
            }
        }
        System.out.println("PASS: measured in " + (System.nanoTime() - started) / 1_000_000_000 + " s, written to " + outDir);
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

    private static void replayDiff(Map<String, String> options) throws IOException {
        String normalize = options.get("normalize");
        ReplayDiff.Result result = ReplayDiff.run(Path.of(required(options, "record")), Path.of(required(options, "replay")),
                normalize == null || normalize.isBlank() ? null : Path.of(normalize), Path.of(required(options, "out-dir")));
        System.out.println(result.status() + ": " + ReplayDiff.markdown(result).lines().findFirst().orElse(""));
        if (!"PASS".equals(result.status())) {
            System.exit("FAIL".equals(result.status()) ? 1 : 2);
        }
    }

    private static void usage() {
        fail("usage: map|map-whole|measure|stage0|rate|boundary-diff|pr-check|pr-publish|board|slice2|demo, see the class comment of Main");
        fail("usage: map|map-whole|measure|stage0|rate|boundary-diff|pr-check|pr-publish|board|slice2|replay-diff, see the class comment of Main");
        fail("usage: map|map-whole|measure|stage0|rate|boundary-diff|pr-check|pr-publish|board|slice2|codeowners|card-scope, see the class comment of Main");
    }

    private static void fail(String message) {
        System.err.println("INVALID: " + message);
        System.exit(2);
    }
}
