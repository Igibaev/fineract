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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Команда board против поддельного GitHub: повторный запуск ничего не пишет, dry-run ничего не пишет, токен не утекает. */
class BoardTest {

    private static final String PROJECT_TOKEN = "proj-secret-0001";
    private static final String REPO_TOKEN = "repo-secret-0002";
    private static final ObjectMapper JSON = new ObjectMapper();

    private FakeGitHub fake;
    private Board.Config config;
    @TempDir
    Path dir;

    @BeforeEach
    void start() throws IOException {
        fake = new FakeGitHub();
        config = Board.Config.read(Path.of("config/board.yaml"));
    }

    @AfterEach
    void stop() {
        fake.server.stop(0);
    }

    private Board board(boolean apply, String projectToken, ByteArrayOutputStream out) {
        GitHub github = new GitHub(fake.url(), projectToken, REPO_TOKEN);
        return new Board(config, github, apply, dir.resolve("journal.jsonl"), new PrintStream(out, true, StandardCharsets.UTF_8), "run-1",
                "tester");
    }

    private Board board(boolean apply) {
        return board(apply, PROJECT_TOKEN, new ByteArrayOutputStream());
    }

    private static Map<String, String> bodies() {
        return Map.of("loanaccount", "## Рейтинг\n\nnumbers");
    }

    @Test
    void configHasSevenFieldsFromSpecAndOneService() {
        assertEquals(List.of("Статус", "Шаг пути", "Исполнитель", "Причина застревания", "Попытки", "Расход", "Сервис"),
                config.fields().stream().map(Board.Field::name).toList());
        assertEquals(8, config.fields().get(0).options().size());
        assertEquals(10, config.fields().get(1).options().size());
        assertEquals("loanaccount", config.services().get(0).name());
    }

    @Test
    void setupTwiceSecondRunWritesNothing() throws IOException {
        board(true).setup();
        assertEquals(7, fake.writes);
        Board second = board(true);
        second.setup();
        assertEquals(7, fake.writes);
        assertEquals(0, second.planned());
    }

    @Test
    void syncTwiceSecondRunWritesNothing() throws IOException {
        board(true).setup();
        int afterSetup = fake.writes;
        board(true).sync(bodies());
        // issue, элемент проекта, четыре поля
        assertEquals(afterSetup + 6, fake.writes);
        assertEquals(Map.of("Статус", "Предложено", "Шаг пути", "1", "Исполнитель", "Человек", "Сервис", "loanaccount"),
                fake.items.values().iterator().next());
        assertTrue(fake.issues.get(0).path("body").asText().startsWith(Board.marker("loanaccount")));
        Board second = board(true);
        second.sync(bodies());
        assertEquals(afterSetup + 6, fake.writes);
        assertEquals(0, second.planned());
    }

    @Test
    void changedRatingUpdatesOnlyTheIssueBody() throws IOException {
        board(true).setup();
        board(true).sync(bodies());
        int before = fake.writes;
        board(true).sync(Map.of("loanaccount", "## Рейтинг\n\nother numbers"));
        assertEquals(before + 1, fake.writes);
        assertEquals(1, fake.issues.size());
    }

    @Test
    void foreignIssueWithMarkerIsNotTaken() throws IOException {
        // чужая issue с тем же маркером, раньше нашей; поддельный сервер фильтр creator не применяет
        ObjectNode foreign = JSON.createObjectNode().put("number", 1).put("node_id", "I_1").put("title", "hello")
                .put("body", "spam " + Board.marker("loanaccount"));
        foreign.putObject("user").put("login", "mallory");
        fake.issues.add(foreign);
        board(true).setup();
        board(true).sync(bodies());
        assertEquals("hello", fake.issues.get(0).path("title").asText());
        assertEquals("spam " + Board.marker("loanaccount"), fake.issues.get(0).path("body").asText());
        assertFalse(fake.items.containsKey("I_1"));
        assertEquals(2, fake.issues.size());
        assertEquals("Сервис-кандидат: loanaccount", fake.issues.get(1).path("title").asText());
        int before = fake.writes;
        board(true).sync(bodies());
        assertEquals(before, fake.writes);
    }

    @Test
    void dryRunWritesNothing() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Board setup = board(false, PROJECT_TOKEN, out);
        setup.setup();
        Board sync = board(false, PROJECT_TOKEN, out);
        sync.sync(bodies());
        assertEquals(0, fake.writes);
        assertEquals(7, setup.planned());
        assertEquals(6, sync.planned());
        String plan = out.toString(StandardCharsets.UTF_8);
        assertTrue(plan.contains("PLAN create_field project field 'Статус' SINGLE_SELECT"), plan);
        assertTrue(plan.contains("PLAN create_issue issue 'Сервис-кандидат: loanaccount'"), plan);
        List<String> journal = Files.readAllLines(dir.resolve("journal.jsonl"));
        assertEquals(13, journal.size());
        JsonNode line = JSON.readTree(journal.get(0));
        assertEquals("dry-run", line.path("decision").asText());
        assertEquals("not executed", line.path("result").asText());
        assertEquals("run-1", line.path("run_id").asText());
        assertEquals("tester", line.path("actor").asText());
    }

    @Test
    void unauthorizedGivesClearErrorWithoutToken() throws IOException {
        String wrong = "wrong-token-9999";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GitHub.Failure error = assertThrows(GitHub.Failure.class, () -> board(true, wrong, out).setup());
        assertTrue(error.getMessage().contains("401"), error.getMessage());
        assertTrue(error.getMessage().contains("CUTTER_PROJECT_TOKEN"), error.getMessage());
        for (String text : List.of(error.getMessage(), out.toString(StandardCharsets.UTF_8))) {
            assertFalse(text.contains(wrong));
            assertFalse(text.contains(PROJECT_TOKEN));
            assertFalse(text.contains(REPO_TOKEN));
        }
        assertEquals(0, fake.writes);
    }

    @Test
    void applyJournalHasEveryWriteWithoutToken() throws IOException {
        board(true).setup();
        board(true).sync(bodies());
        String journal = Files.readString(dir.resolve("journal.jsonl"));
        assertEquals(13, journal.lines().count());
        assertTrue(journal.lines().allMatch(l -> l.contains("\"decision\":\"apply\"") && l.contains("\"result\":\"ok\"")), journal);
        assertFalse(journal.contains(PROJECT_TOKEN) || journal.contains(REPO_TOKEN));
    }

    /** Поддельный GitHub: GraphQL проекта и REST issues, с состоянием в памяти и счётчиком запросов на запись. */
    private static final class FakeGitHub {

        final HttpServer server;
        final ArrayNode fields = JSON.createArrayNode();
        final List<ObjectNode> issues = new java.util.ArrayList<>();
        /** Элементы проекта: узел issue -> значения полей по имени поля. */
        final Map<String, Map<String, String>> items = new LinkedHashMap<>();
        int writes;
        private int ids;

        FakeGitHub() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private String id(String prefix) {
            return prefix + "_" + (++ids);
        }

        private void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            boolean graphql = path.equals("/graphql");
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!("Bearer " + (graphql ? PROJECT_TOKEN : REPO_TOKEN)).equals(auth)) {
                respond(exchange, 401, "{\"message\":\"Bad credentials\"}");
                return;
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode answer = graphql ? graphql(JSON.readTree(body)) : rest(exchange.getRequestMethod(), exchange.getRequestURI().getQuery(), path, body);
            respond(exchange, 200, JSON.writeValueAsString(answer));
        }

        private JsonNode graphql(JsonNode request) {
            String query = request.path("query").asText();
            JsonNode input = request.path("variables").path("input");
            ObjectNode data = JSON.createObjectNode();
            if (query.startsWith("mutation")) {
                writes++;
            }
            if (query.contains("createProjectV2Field")) {
                ObjectNode field = fields.addObject().put("id", id("F")).put("name", input.path("name").asText())
                        .put("dataType", input.path("dataType").asText());
                if (input.has("singleSelectOptions")) {
                    ArrayNode options = field.putArray("options");
                    input.path("singleSelectOptions").forEach(o -> options.addObject().put("id", id("O")).put("name", o.path("name").asText()));
                }
                data.putObject("createProjectV2Field").putObject("projectV2Field").put("id", field.path("id").asText());
            } else if (query.contains("addProjectV2ItemById")) {
                items.put(input.path("contentId").asText(), new LinkedHashMap<>());
                data.putObject("addProjectV2ItemById").putObject("item").put("id", "ITEM:" + input.path("contentId").asText());
            } else if (query.contains("updateProjectV2ItemFieldValue")) {
                JsonNode field = find(input.path("fieldId").asText());
                JsonNode value = input.path("value");
                String text = value.has("singleSelectOptionId") ? optionName(field, value.path("singleSelectOptionId").asText())
                        : value.has("number") ? value.path("number").asText() : value.path("text").asText();
                items.get(input.path("itemId").asText().substring("ITEM:".length())).put(field.path("name").asText(), text);
                data.putObject("updateProjectV2ItemFieldValue").putObject("projectV2Item").put("id", input.path("itemId").asText());
            } else if (query.contains("projectV2(number")) {
                ObjectNode project = data.putObject("user").putObject("projectV2").put("id", "P_1");
                project.putObject("fields").set("nodes", fields.deepCopy());
            } else if (query.contains("projectItems")) {
                String issue = request.path("variables").path("issue").asText();
                ArrayNode nodes = data.putObject("node").putObject("projectItems").putArray("nodes");
                if (items.containsKey(issue)) {
                    ObjectNode item = nodes.addObject().put("id", "ITEM:" + issue);
                    item.putObject("project").put("id", "P_1");
                    ArrayNode values = item.putObject("fieldValues").putArray("nodes");
                    items.get(issue).forEach((name, value) -> {
                        String type = find(fieldId(name)).path("dataType").asText();
                        ObjectNode v = values.addObject();
                        switch (type) {
                            case "SINGLE_SELECT" -> v.put("name", value);
                            case "NUMBER" -> v.put("number", Double.parseDouble(value));
                            default -> v.put("text", value);
                        }
                        v.putObject("field").put("name", name);
                    });
                }
            }
            return JSON.createObjectNode().set("data", data);
        }

        private JsonNode rest(String method, String query, String path, String body) throws IOException {
            if (!method.equals("GET")) {
                writes++;
            }
            if (method.equals("GET")) {
                ArrayNode page = JSON.createArrayNode();
                if (query.contains("page=1")) {
                    issues.forEach(page::add);
                }
                return page;
            }
            JsonNode request = JSON.readTree(body);
            if (method.equals("POST")) {
                int number = issues.size() + 1;
                ObjectNode issue = JSON.createObjectNode().put("number", number).put("node_id", "I_" + number)
                        .put("title", request.path("title").asText()).put("body", request.path("body").asText());
                issue.putObject("user").put("login", "github-actions[bot]");
                issues.add(issue);
                return issue;
            }
            ObjectNode issue = issues.get(Integer.parseInt(path.substring(path.lastIndexOf('/') + 1)) - 1);
            issue.put("title", request.path("title").asText()).put("body", request.path("body").asText());
            return issue;
        }

        private JsonNode find(String fieldId) {
            for (JsonNode field : fields) {
                if (field.path("id").asText().equals(fieldId)) {
                    return field;
                }
            }
            throw new IllegalStateException("no field " + fieldId);
        }

        private String fieldId(String name) {
            for (JsonNode field : fields) {
                if (field.path("name").asText().equals(name)) {
                    return field.path("id").asText();
                }
            }
            throw new IllegalStateException("no field " + name);
        }

        private static String optionName(JsonNode field, String optionId) {
            for (JsonNode option : field.path("options")) {
                if (option.path("id").asText().equals(optionId)) {
                    return option.path("name").asText();
                }
            }
            throw new IllegalStateException("no option " + optionId);
        }

        private static void respond(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }
    }
}
