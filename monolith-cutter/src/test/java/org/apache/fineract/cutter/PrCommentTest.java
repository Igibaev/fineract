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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Срез 4, T4.1 и T4.3: один комментарий на PR, обновление вместо нового, снятие, статус проверки — против поддельного GitHub. */
class PrCommentTest {

    private static final String TOKEN = "repo-secret-0003";
    private static final ObjectMapper JSON = new ObjectMapper();

    private Fake fake;
    @TempDir
    Path dir;

    @BeforeEach
    void start() throws IOException {
        fake = new Fake();
    }

    @AfterEach
    void stop() {
        fake.server.stop(0);
    }

    private List<String> publish(PrCheck.Result result, boolean apply) throws IOException {
        GitHub github = new GitHub(fake.url(), null, TOKEN);
        return new PrComment(github, "o/r", 7, "headsha", apply, dir.resolve("journal.jsonl"), "run-1", "tester").publish(result);
    }

    private static PrCheck.Result fail(String text) {
        return new PrCheck.Result(PrCheck.Status.FAIL, "neutral", PrCheck.MARKER + "\n" + text + "\n", "summary");
    }

    private static PrCheck.Result pass() {
        return new PrCheck.Result(PrCheck.Status.PASS, "success", "", "summary");
    }

    @Test
    void firstFailCreatesOneCommentAndNeutralCheck() throws IOException {
        List<String> actions = publish(fail("A"), true);
        assertEquals(List.of("create_comment o/r#7", "create_check o/r@headsha neutral"), actions);
        assertEquals(1, fake.comments.size());
        assertEquals("neutral", fake.checks.get(0).path("conclusion").asText());
        assertEquals("headsha", fake.checks.get(0).path("head_sha").asText());
        assertEquals("FAIL", fake.checks.get(0).path("output").path("title").asText());
    }

    @Test
    void secondCommitUpdatesTheSameComment() throws IOException {
        publish(fail("A"), true);
        long id = fake.comments.get(0).path("id").asLong();
        List<String> actions = publish(fail("B"), true);
        assertEquals(List.of("update_comment o/r#7 " + id, "create_check o/r@headsha neutral"), actions);
        assertEquals(1, fake.comments.size());
        assertTrue(fake.comments.get(0).path("body").asText().contains("B"));
    }

    @Test
    void sameResultAgainWritesNoComment() throws IOException {
        publish(fail("A"), true);
        List<String> actions = publish(fail("A"), true);
        assertEquals(List.of("create_check o/r@headsha neutral"), actions);
    }

    @Test
    void passWithoutOldCommentWritesNoComment() throws IOException {
        assertEquals(List.of("create_check o/r@headsha success"), publish(pass(), true));
        assertEquals(0, fake.comments.size());
    }

    @Test
    void passAfterFailMarksTheOldCommentResolved() throws IOException {
        publish(fail("A"), true);
        publish(pass(), true);
        String body = fake.comments.get(0).path("body").asText();
        assertTrue(body.startsWith(PrCheck.MARKER), body);
        assertTrue(body.contains("Снято"), body);
        assertTrue(body.contains("~~"), body);
        // повторный PASS не переписывает снятый комментарий
        assertEquals(List.of("create_check o/r@headsha success"), publish(pass(), true));
    }

    @Test
    void foreignCommentWithMarkerIsNotTaken() throws IOException {
        fake.add("someone", PrCheck.MARKER + "\nfake");
        publish(fail("A"), true);
        assertEquals(2, fake.comments.size());
        assertEquals("someone", fake.comments.get(0).path("user").path("login").asText());
        assertTrue(fake.comments.get(0).path("body").asText().endsWith("fake"));
    }

    @Test
    void invalidLeavesTheCommentAlone() throws IOException {
        publish(fail("A"), true);
        PrCheck.Result invalid = PrCheck.invalid("merge ref is for another head", false);
        assertEquals(List.of("create_check o/r@headsha failure"), publish(invalid, true));
        assertTrue(fake.comments.get(0).path("body").asText().contains("A"));
        assertEquals("INVALID", fake.checks.get(1).path("output").path("title").asText());
    }

    @Test
    void dryRunWritesNothingButPlansAndJournals() throws IOException {
        List<String> actions = publish(fail("A"), false);
        assertEquals(List.of("create_comment o/r#7", "create_check o/r@headsha neutral"), actions);
        assertEquals(0, fake.writes);
        String journal = Files.readString(dir.resolve("journal.jsonl"));
        assertEquals(2, journal.lines().count());
        assertTrue(journal.contains("\"result\":\"not executed\""), journal);
        assertTrue(journal.contains("\"rule\":\"pr-check/1\""), journal);
    }

    @Test
    void journalHasNoToken() throws IOException {
        publish(fail("A"), true);
        String journal = Files.readString(dir.resolve("journal.jsonl"));
        assertFalse(journal.contains(TOKEN));
        assertTrue(journal.contains("\"result\":\"ok\""), journal);
    }

    /** Поддельный GitHub: комментарии issue и check runs одного репозитория. */
    private static final class Fake {

        final HttpServer server;
        final List<ObjectNode> comments = new ArrayList<>();
        final List<JsonNode> checks = new ArrayList<>();
        int writes;
        long nextId = 100;

        Fake() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void add(String login, String body) {
            ObjectNode c = JSON.createObjectNode().put("id", nextId++).put("body", body);
            c.putObject("user").put("login", login);
            comments.add(c);
        }

        private void handle(HttpExchange ex) throws IOException {
            if (!("Bearer " + TOKEN).equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                reply(ex, 401, JSON.createObjectNode());
                return;
            }
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            String query = ex.getRequestURI().getQuery();
            JsonNode body = method.equals("GET") ? null : JSON.readTree(ex.getRequestBody());
            if (!method.equals("GET")) {
                writes++;
            }
            if (method.equals("GET") && path.equals("/repos/o/r/issues/7/comments")) {
                ArrayNode page = JSON.createArrayNode();
                if (query != null && List.of(query.split("&")).contains("page=1")) {
                    comments.forEach(page::add);
                }
                reply(ex, 200, page);
            } else if (method.equals("POST") && path.equals("/repos/o/r/issues/7/comments")) {
                add("github-actions[bot]", body.path("body").asText());
                reply(ex, 201, comments.get(comments.size() - 1));
            } else if (method.equals("PATCH") && path.startsWith("/repos/o/r/issues/comments/")) {
                long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                ObjectNode c = comments.stream().filter(x -> x.path("id").asLong() == id).findFirst().orElseThrow();
                c.put("body", body.path("body").asText());
                reply(ex, 200, c);
            } else if (method.equals("POST") && path.equals("/repos/o/r/check-runs")) {
                checks.add(body);
                reply(ex, 201, JSON.createObjectNode().put("id", 1));
            } else {
                reply(ex, 404, JSON.createObjectNode());
            }
        }

        private static void reply(HttpExchange ex, int status, JsonNode body) throws IOException {
            byte[] bytes = JSON.writeValueAsBytes(body);
            ex.sendResponseHeaders(status, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        }
    }
}
