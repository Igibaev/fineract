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

/** Команда board setup против поддельного GitHub: повторный запуск ничего не пишет, dry-run ничего не пишет, токен не утекает. Карточки — {@link BoardSyncTest}. */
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
        assertEquals(11, fake.writes);
        Board second = board(true);
        second.setup();
        assertEquals(11, fake.writes);
        assertEquals(0, second.planned());
    }

    @Test
    void stepFieldWithOldNumberOptionsIsUpdatedToStepLabelsOnce() throws IOException {
        // доска 16.12: поле «Шаг пути» создано с вариантами "1".."10"; колонки вида «Путь сервиса» были голыми цифрами
        ObjectNode step = fake.fields.addObject().put("id", "F_step").put("databaseId", 1004).put("name", "Шаг пути")
                .put("dataType", "SINGLE_SELECT");
        ArrayNode old = step.putArray("options");
        for (int i = 1; i <= 10; i++) {
            old.addObject().put("id", "O_" + i).put("name", String.valueOf(i));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        board(true, PROJECT_TOKEN, out).setup();
        String log = out.toString(StandardCharsets.UTF_8);
        assertTrue(log.contains("APPLY update_field project field 'Шаг пути' options [1 · Выбор куска и граница"), log);
        assertTrue(log.contains("removed [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]"), log);
        List<String> names = new java.util.ArrayList<>();
        step.path("options").forEach(o -> names.add(o.path("name").asText()));
        assertEquals(config.fields().get(1).options(), names);
        Board second = board(true);
        second.setup();
        assertEquals(0, second.planned());
    }

    @Test
    void configStepOptionsMustMatchPathSteps() throws IOException {
        Path bad = dir.resolve("board.yaml");
        Files.writeString(bad, Files.readString(Path.of("config/board.yaml")).replace("\"2 · Тесты на границу\"", "\"2\""));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Board.Config.read(bad));
        assertTrue(e.getMessage().contains("2 · Тесты на границу"), e.getMessage());
    }

    @Test
    void dryRunWritesNothing() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Board setup = board(false, PROJECT_TOKEN, out);
        setup.setup();
        assertEquals(0, fake.writes);
        assertEquals(7, setup.planned());
        assertEquals(4, setup.viewsPlanned());
        String plan = out.toString(StandardCharsets.UTF_8);
        assertTrue(plan.contains("PLAN create_field project field 'Статус' SINGLE_SELECT"), plan);
        assertTrue(plan.contains("PLAN create_view project view 'Всё, что стоит'"), plan);
        List<String> journal = Files.readAllLines(dir.resolve("journal.jsonl"));
        assertEquals(11, journal.size());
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
        String journal = Files.readString(dir.resolve("journal.jsonl"));
        assertEquals(11, journal.lines().count());
        assertTrue(journal.lines().allMatch(l -> l.contains("\"decision\":\"apply\"") && l.contains("\"result\":\"ok\"")), journal);
        assertFalse(journal.contains(PROJECT_TOKEN) || journal.contains(REPO_TOKEN));
    }

    @Test
    void configHasFourViewsFromSpec() {
        assertEquals(List.of("Всё, что стоит", "Моя очередь", "Путь сервиса", "Расход"), config.views().stream().map(Board.View::name).toList());
        java.util.Set<String> fieldNames = new java.util.HashSet<>(List.of("Title", "Assignees"));
        config.fields().forEach(f -> fieldNames.add(f.name()));
        for (Board.View view : config.views()) {
            List<String> used = new java.util.ArrayList<>(view.fields());
            view.sortBy().forEach(o -> used.add(o.field()));
            if (view.groupBy() != null) {
                used.add(view.groupBy());
            }
            if (view.columnsBy() != null) {
                used.add(view.columnsBy());
            }
            assertTrue(fieldNames.containsAll(used), view.name() + " uses a field the board does not have: " + used);
            assertFalse(used.contains("Status"), view.name() + " shows the built-in Status");
        }
    }

    @Test
    void viewsAreCreatedByFieldNumbersWithoutBuiltInStatus() throws IOException {
        board(true).setup();
        assertEquals(4, fake.viewRequests.size());
        assertTrue(fake.viewVersions.stream().allMatch(GitHub.PROJECT_VIEWS_VERSION::equals), fake.viewVersions.toString());
        Map<String, Long> number = new LinkedHashMap<>();
        fake.fields.forEach(f -> number.put(f.path("name").asText(), f.path("databaseId").asLong()));
        JsonNode stuck = fake.viewRequests.get(0);
        assertEquals("Всё, что стоит", stuck.path("name").asText());
        assertEquals("table", stuck.path("layout").asText());
        assertEquals("статус:Застрял", stuck.path("filter").asText());
        assertEquals(number.get("Причина застревания"), stuck.path("group_by").get(0).asLong());
        assertEquals(number.get("Title"), stuck.path("visible_fields").get(0).asLong());
        JsonNode path = fake.viewRequests.get(2);
        assertEquals("board", path.path("layout").asText());
        assertEquals(number.get("Шаг пути"), path.path("vertical_group_by").get(0).asLong());
        JsonNode spend = fake.viewRequests.get(3);
        assertEquals(number.get("Расход"), spend.path("sort_by").get(1).get(0).asLong());
        assertEquals("desc", spend.path("sort_by").get(1).get(1).asText());
        for (JsonNode request : fake.viewRequests) {
            for (String key : List.of("visible_fields", "group_by", "vertical_group_by", "sort_by")) {
                String text = request.path(key).toString();
                assertFalse(text.contains(String.valueOf(number.get("Status"))), request.path("name") + " " + key + " " + text);
                assertFalse(text.matches(".*\\b0\\b.*"), request.path("name") + " " + key + " refers to a missing field: " + text);
            }
        }
    }

    @Test
    void viewPathUsesTheLoginLikeGitHubsOwnClient() throws IOException {
        Board setup = board(true);
        setup.setup();
        assertEquals(4, setup.viewsPlanned());
        assertEquals(7, setup.planned());
        assertTrue(fake.viewPaths.stream().allMatch("/users/Igibaev/projectsV2/6/views"::equals), fake.viewPaths.toString());
    }

    @Test
    void loginRefusedWith404TheUserNumberIsTried() throws IOException {
        fake.viewPath = "/users/4242/projectsV2/6/views";
        Board setup = board(true);
        setup.setup();
        assertEquals(0, setup.viewsFailed());
        assertEquals(4, fake.views.size());
        assertEquals(List.of("/users/Igibaev/projectsV2/6/views", "/users/4242/projectsV2/6/views"), fake.viewPaths.subList(0, 2));
    }

    @Test
    void bothPathsRefusedTheViewIsAWarningNotAWriteSoTheRepeatCheckStaysGreen() throws IOException {
        fake.viewPath = "/nowhere";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Board setup = board(true, PROJECT_TOKEN, out);
        setup.setup();
        assertEquals(4, setup.viewsFailed());
        Board repeat = board(false);
        repeat.setup();
        assertEquals(0, repeat.planned(), "fields exist; missing views do not count as writes");
        assertEquals(4, repeat.viewsPlanned());
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("at /users/4242/projectsV2/6/views: GitHub answered 404"));
    }

    @Test
    void existingViewIsLeftAlone() throws IOException {
        fake.views.addObject().put("name", "Моя очередь");
        board(true).setup();
        assertEquals(List.of("Всё, что стоит", "Путь сервиса", "Расход"), fake.viewRequests.stream().map(v -> v.path("name").asText()).toList());
    }

    @Test
    void refusedViewDoesNotStopSetupAndPointsToTheProcedure() throws IOException {
        fake.viewStatus = 422;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Board setup = board(true, PROJECT_TOKEN, out);
        setup.setup();
        assertEquals(4, setup.viewsFailed());
        assertEquals(7, setup.planned());
        String log = out.toString(StandardCharsets.UTF_8);
        assertTrue(log.contains("WARN project view 'Расход' is not created: create view Расход at /users/Igibaev/projectsV2/6/views: GitHub answered 422 (Validation Failed)"), log);
        assertEquals(4, fake.viewPaths.size(), "422 is not retried by the user number");
        assertTrue(log.contains("docs/procedures/board-views.md"), log);
        String journal = Files.readString(dir.resolve("journal.jsonl"));
        assertEquals(4, journal.lines().filter(l -> l.contains("\"action\":\"create_view\"") && l.contains("\"result\":\"error: ")).count());
    }

    /** Поддельный GitHub: GraphQL проекта и REST issues, с состоянием в памяти и счётчиком запросов на запись. */
    private static final class FakeGitHub {

        final HttpServer server;
        final ArrayNode fields = JSON.createArrayNode();
        final ArrayNode views = JSON.createArrayNode();
        /** Тела запросов на вид и их заголовки версии API. */
        final List<JsonNode> viewRequests = new java.util.ArrayList<>();
        final List<String> viewVersions = new java.util.ArrayList<>();
        /** Ответ на создание вида; 201 — создан. */
        int viewStatus = 201;
        /** Путь, по которому фейк создаёт вид; остальные пути /users/... — 404. Все попытки — в viewPaths. */
        String viewPath = "/users/Igibaev/projectsV2/6/views";
        final List<String> viewPaths = new java.util.ArrayList<>();
        final List<ObjectNode> issues = new java.util.ArrayList<>();
        /** Элементы проекта: узел issue -> значения полей по имени поля. */
        final Map<String, Map<String, String>> items = new LinkedHashMap<>();
        int writes;
        private int ids;

        FakeGitHub() throws IOException {
            // встроенные поля проекта есть всегда
            fields.addObject().put("id", "F_title").put("databaseId", 1001).put("name", "Title").put("dataType", "TITLE");
            fields.addObject().put("id", "F_assignees").put("databaseId", 1002).put("name", "Assignees").put("dataType", "ASSIGNEES");
            fields.addObject().put("id", "F_status").put("databaseId", 1003).put("name", "Status").put("dataType", "SINGLE_SELECT")
                    .putArray("options").addObject().put("id", "O_todo").put("name", "Todo");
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
            boolean project = graphql || path.startsWith("/users/");
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!("Bearer " + (project ? PROJECT_TOKEN : REPO_TOKEN)).equals(auth)) {
                respond(exchange, 401, "{\"message\":\"Bad credentials\"}");
                return;
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (path.startsWith("/users/")) {
                writes++;
                viewPaths.add(path);
                if (!path.equals(viewPath) || !exchange.getRequestMethod().equals("POST")) {
                    respond(exchange, 404, "{\"message\":\"Not Found\"}");
                    return;
                }
                JsonNode request = JSON.readTree(body);
                viewRequests.add(request);
                viewVersions.add(exchange.getRequestHeaders().getFirst("X-GitHub-Api-Version"));
                if (viewStatus != 201) {
                    respond(exchange, viewStatus, "{\"message\":\"Validation Failed\"}");
                    return;
                }
                views.addObject().put("name", request.path("name").asText());
                respond(exchange, 201, JSON.writeValueAsString(request));
                return;
            }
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
                ObjectNode field = fields.addObject().put("id", id("F")).put("databaseId", 2000 + ids).put("name", input.path("name").asText())
                        .put("dataType", input.path("dataType").asText());
                if (input.has("singleSelectOptions")) {
                    ArrayNode options = field.putArray("options");
                    input.path("singleSelectOptions").forEach(o -> options.addObject().put("id", id("O")).put("name", o.path("name").asText()));
                }
                data.putObject("createProjectV2Field").putObject("projectV2Field").put("id", field.path("id").asText());
            } else if (query.contains("updateProjectV2Field(")) {
                ObjectNode field = (ObjectNode) find(input.path("fieldId").asText());
                ArrayNode options = field.putArray("options");
                input.path("singleSelectOptions").forEach(o -> options.addObject().put("id", id("O")).put("name", o.path("name").asText()));
                data.putObject("updateProjectV2Field").putObject("projectV2Field").put("id", field.path("id").asText());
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
                ObjectNode user = data.putObject("user").put("databaseId", 4242);
                ObjectNode project = user.putObject("projectV2").put("id", "P_1");
                project.putObject("fields").set("nodes", fields.deepCopy());
                project.putObject("views").set("nodes", views.deepCopy());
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
