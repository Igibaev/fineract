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
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Публикация итога проверки границ в PR: один комментарий системы на PR (маркер {@link PrCheck#MARKER} и автор
 * {@code github-actions[bot]}), обновляется, а не плодится; нет новых связей — прежний помечается снятым; итог проверки —
 * check run на голове PR. Состояние только на GitHub. Каждая запись — строка журнала JSONL (Д17), токен в журнал не попадает.
 */
public final class PrComment {

    static final String AUTHOR = "github-actions[bot]";
    static final String CHECK_NAME = "Cutter boundaries";
    private static final String RULE = "pr-check/1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final GitHub github;
    private final String repo;
    private final int pr;
    private final String headSha;
    private final boolean apply;
    private final Path journal;
    private final String runId;
    private final String actor;

    public PrComment(GitHub github, String repo, int pr, String headSha, boolean apply, Path journal, String runId, String actor) {
        this.github = github;
        this.repo = repo;
        this.pr = pr;
        this.headSha = headSha;
        this.apply = apply;
        this.journal = journal;
        this.runId = runId;
        this.actor = actor;
    }

    private record Existing(long id, String body) {}

    /** Публикует итог; возвращает список действий (в dry-run — план, ничего не записано). */
    public List<String> publish(PrCheck.Result result) throws IOException {
        List<String> actions = new ArrayList<>();
        Optional<Existing> existing = result.status() == PrCheck.Status.INVALID ? Optional.empty() : find();
        String body = switch (result.status()) {
            case FAIL, BLOCKED -> result.comment();
            case PASS -> existing.filter(c -> !c.body().contains("**Снято.**")).map(c -> PrCheck.resolved(c.body(), headSha)).orElse(null);
            case INVALID -> null;
        };
        if (body != null && !(existing.isPresent() && normalize(existing.get().body()).equals(normalize(body)))) {
            ObjectNode request = JSON.createObjectNode().put("body", body);
            if (existing.isPresent()) {
                long id = existing.get().id();
                write(actions, "update_comment " + repo + "#" + pr + " " + id,
                        () -> github.rest("update comment", "PATCH", "/repos/" + repo + "/issues/comments/" + id, request));
            } else {
                write(actions, "create_comment " + repo + "#" + pr,
                        () -> github.rest("create comment", "POST", "/repos/" + repo + "/issues/" + pr + "/comments", request));
            }
        }
        ObjectNode check = JSON.createObjectNode().put("name", CHECK_NAME).put("head_sha", headSha).put("status", "completed")
                .put("conclusion", result.conclusion());
        check.putObject("output").put("title", result.status().name()).put("summary", truncate(result.summary()));
        write(actions, "create_check " + repo + "@" + headSha + " " + result.conclusion(),
                () -> github.rest("create check run", "POST", "/repos/" + repo + "/check-runs", check));
        return actions;
    }

    /** Комментарий системы в PR: с маркером и от бота Actions. Чужой комментарий с маркером не берётся. */
    private Optional<Existing> find() throws IOException {
        for (int page = 1; page <= 50; page++) {
            JsonNode list = github.rest("list comments", "GET", "/repos/" + repo + "/issues/" + pr + "/comments?per_page=100&page=" + page, null);
            if (!list.isArray() || list.isEmpty()) {
                return Optional.empty();
            }
            for (JsonNode c : list) {
                if (AUTHOR.equals(c.path("user").path("login").asText()) && c.path("body").asText().startsWith(PrCheck.MARKER)) {
                    return Optional.of(new Existing(c.path("id").asLong(), c.path("body").asText()));
                }
            }
        }
        return Optional.empty();
    }

    /** Предел тела check run у GitHub — 65 535 символов; режем с пометкой. */
    private static String truncate(String text) {
        int limit = 60_000;
        return text.length() <= limit ? text : text.substring(0, limit) + "\n\n(обрезано)";
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").strip();
    }

    private interface Call {
        JsonNode run() throws IOException;
    }

    private void write(List<String> actions, String action, Call call) throws IOException {
        actions.add(action);
        if (!apply) {
            journal(action, "not executed");
            return;
        }
        try {
            call.run();
            journal(action, "ok");
        } catch (IOException e) {
            journal(action, "error: " + e.getMessage());
            throw e;
        }
    }

    private void journal(String action, String result) throws IOException {
        if (journal == null) {
            return;
        }
        int space = action.indexOf(' ');
        ObjectNode line = JSON.createObjectNode().put("time", Instant.now().toString()).put("run_id", runId).put("actor", actor)
                .put("action", action.substring(0, space)).put("resource", action.substring(space + 1))
                .put("decision", apply ? "apply" : "dry-run").put("rule", RULE).put("result", result);
        if (journal.toAbsolutePath().getParent() != null) {
            Files.createDirectories(journal.toAbsolutePath().getParent());
        }
        Files.writeString(journal, JSON.writeValueAsString(line) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }
}
