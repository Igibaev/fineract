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
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Поддельный GitHub для синхронизации доски: поля и элементы проекта (GraphQL), issues, дочерние, blocked by, комментарии,
 * исполнители, PR, коммиты и check runs (REST). Заголовок {@code Date} ставит сам {@code HttpServer} JDK по настоящим часам,
 * поэтому события тест кладёт в прошлое ({@code now} — время, которым сервер помечает созданное). {@code failAfterWrites} обрывает
 * запуск ответом 500 после заданного числа записей — «процесс убит посреди запуска».
 */
final class FakeBoardServer {

    static final String PROJECT_TOKEN = "proj-secret-0101";
    static final String REPO_TOKEN = "repo-secret-0202";
    static final String BOT = "github-actions[bot]";
    private static final ObjectMapper JSON = new ObjectMapper();

    final HttpServer server;
    final ArrayNode fields = JSON.createArrayNode();
    final List<ObjectNode> issues = new ArrayList<>();
    /** Элемент проекта по номеру issue: поля по имени. */
    final Map<Integer, Map<String, String>> items = new LinkedHashMap<>();
    final Map<Integer, Set<Integer>> subIssues = new LinkedHashMap<>();
    final Map<Integer, Set<Integer>> blockedBy = new LinkedHashMap<>();
    final Map<Integer, List<ObjectNode>> comments = new LinkedHashMap<>();
    final Map<Integer, ObjectNode> pulls = new LinkedHashMap<>();
    final Map<String, ArrayNode> checkRuns = new LinkedHashMap<>();
    Instant now = Instant.now().minus(java.time.Duration.ofHours(2)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    int writes;
    int failAfterWrites = Integer.MAX_VALUE;
    private int ids;

    FakeBoardServer(Board.Config config) throws IOException {
        for (Board.Field f : config.fields()) {
            ObjectNode field = fields.addObject().put("id", "F_" + (++ids)).put("name", f.name()).put("dataType", f.type());
            ArrayNode options = field.putArray("options");
            f.options().forEach(o -> options.addObject().put("id", "O_" + (++ids)).put("name", o));
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void stop() {
        server.stop(0);
    }

    ObjectNode issue(int number) {
        return issues.stream().filter(i -> i.path("number").asInt() == number).findFirst().orElseThrow();
    }

    /** Номер issue карточки по маркеру в теле. */
    int number(String marker) {
        return issues.stream().filter(i -> i.path("body").asText().contains(marker)).findFirst().orElseThrow().path("number").asInt();
    }

    ObjectNode addIssue(String author, String title, String body) {
        int number = issues.size() + 1;
        ObjectNode issue = JSON.createObjectNode().put("number", number).put("id", 9000 + number).put("node_id", "I_" + number).put("title", title)
                .put("body", body).put("created_at", now.toString());
        issue.putObject("user").put("login", author);
        issue.putArray("assignees");
        issues.add(issue);
        return issue;
    }

    ObjectNode comment(int issue, String author, Instant at, String body) {
        ObjectNode c = JSON.createObjectNode().put("id", ++ids).put("body", body).put("created_at", at.toString());
        c.putObject("user").put("login", author);
        comments.computeIfAbsent(issue, k -> new ArrayList<>()).add(c);
        return c;
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        boolean graphql = path.equals("/graphql");
        if (!("Bearer " + (graphql ? PROJECT_TOKEN : REPO_TOKEN)).equals(ex.getRequestHeaders().getFirst("Authorization"))) {
            respond(ex, 401, JSON.createObjectNode());
            return;
        }
        String method = ex.getRequestMethod();
        JsonNode body = method.equals("GET") ? null : JSON.readTree(ex.getRequestBody());
        boolean write = graphql ? body.path("query").asText().startsWith("mutation") : !method.equals("GET");
        if (write) {
            if (writes >= failAfterWrites) {
                respond(ex, 500, JSON.createObjectNode().put("message", "killed"));
                return;
            }
            writes++;
        }
        respond(ex, 200, graphql ? graphql(body) : rest(method, path, ex.getRequestURI().getQuery(), body));
    }

    private JsonNode graphql(JsonNode request) {
        String query = request.path("query").asText();
        JsonNode input = request.path("variables").path("input");
        ObjectNode data = JSON.createObjectNode();
        if (query.contains("addProjectV2ItemById")) {
            int number = Integer.parseInt(input.path("contentId").asText().substring(2));
            items.putIfAbsent(number, new LinkedHashMap<>());
            data.putObject("addProjectV2ItemById").putObject("item").put("id", "ITEM_" + number);
        } else if (query.contains("updateProjectV2ItemFieldValue")) {
            JsonNode field = field(input.path("fieldId").asText());
            JsonNode value = input.path("value");
            String text = value.has("singleSelectOptionId") ? option(field, value.path("singleSelectOptionId").asText())
                    : value.has("number") ? BoardPlan.number(value.path("number").asDouble()) : value.path("text").asText();
            items.get(item(input)).put(field.path("name").asText(), text);
            data.putObject("updateProjectV2ItemFieldValue").putObject("projectV2Item").put("id", input.path("itemId").asText());
        } else if (query.contains("clearProjectV2ItemFieldValue")) {
            items.get(item(input)).remove(field(input.path("fieldId").asText()).path("name").asText());
            data.putObject("clearProjectV2ItemFieldValue").putObject("projectV2Item").put("id", input.path("itemId").asText());
        } else if (query.contains("items(first")) {
            ObjectNode page = data.putObject("user").putObject("projectV2").putObject("items");
            page.putObject("pageInfo").put("hasNextPage", false);
            ArrayNode nodes = page.putArray("nodes");
            items.forEach((number, values) -> {
                ObjectNode node = nodes.addObject().put("id", "ITEM_" + number);
                node.putObject("content").put("number", number).putObject("repository").put("nameWithOwner", "Igibaev/fineract");
                ArrayNode v = node.putObject("fieldValues").putArray("nodes");
                values.forEach((name, value) -> {
                    ObjectNode n = v.addObject();
                    switch (fieldByName(name).path("dataType").asText()) {
                        case "SINGLE_SELECT" -> n.put("name", value);
                        case "NUMBER" -> n.put("number", Double.parseDouble(value));
                        default -> n.put("text", value);
                    }
                    n.putObject("field").put("name", name);
                });
            });
        } else if (query.contains("projectV2(number")) {
            ObjectNode project = data.putObject("user").putObject("projectV2").put("id", "P_1");
            project.putObject("fields").set("nodes", fields.deepCopy());
        }
        return JSON.createObjectNode().set("data", data);
    }

    private static int item(JsonNode input) {
        return Integer.parseInt(input.path("itemId").asText().substring("ITEM_".length()));
    }

    private JsonNode rest(String method, String path, String query, JsonNode body) {
        String[] p = path.split("/");
        // /repos/Igibaev/fineract/issues[/N[/sub_issues|/comments|/assignees|/dependencies/blocked_by]]
        if (p.length >= 5 && p[4].equals("issues")) {
            if (p.length == 5 && method.equals("GET")) {
                ArrayNode page = JSON.createArrayNode();
                if (query.contains("&page=1")) {
                    issues.forEach(page::add);
                }
                return page;
            }
            if (p.length == 5) {
                return addIssue(BOT, body.path("title").asText(), body.path("body").asText());
            }
            int n = Integer.parseInt(p[5]);
            String tail = p.length > 6 ? String.join("/", java.util.Arrays.copyOfRange(p, 6, p.length)) : "";
            switch (tail) {
                case "" -> {
                    issue(n).put("title", body.path("title").asText()).put("body", body.path("body").asText());
                    return issue(n);
                }
                case "sub_issues" -> {
                    if (method.equals("POST")) {
                        subIssues.computeIfAbsent(n, k -> new LinkedHashSet<>()).add(body.path("sub_issue_id").asInt() - 9000);
                        return issue(n);
                    }
                    return list(subIssues.getOrDefault(n, Set.of()));
                }
                case "dependencies/blocked_by" -> {
                    if (method.equals("POST")) {
                        blockedBy.computeIfAbsent(n, k -> new LinkedHashSet<>()).add(body.path("issue_id").asInt() - 9000);
                        return issue(n);
                    }
                    return list(blockedBy.getOrDefault(n, Set.of()));
                }
                case "comments" -> {
                    if (method.equals("POST")) {
                        return comment(n, BOT, now, body.path("body").asText());
                    }
                    ArrayNode all = JSON.createArrayNode();
                    comments.getOrDefault(n, List.of()).forEach(all::add);
                    return all;
                }
                case "assignees" -> {
                    body.path("assignees").forEach(a -> ((ArrayNode) issue(n).path("assignees")).addObject().put("login", a.asText()));
                    return issue(n);
                }
                default -> throw new IllegalStateException(path);
            }
        }
        if (p.length >= 6 && p[4].equals("pulls")) {
            ObjectNode pull = pulls.get(Integer.parseInt(p[5]));
            return p.length == 6 ? pull : pull.path("commits");
        }
        if (p.length >= 7 && p[4].equals("commits")) {
            ObjectNode result = JSON.createObjectNode();
            result.set("check_runs", checkRuns.getOrDefault(p[5], JSON.createArrayNode()));
            return result;
        }
        throw new IllegalStateException(method + " " + path);
    }

    private ArrayNode list(Set<Integer> numbers) {
        ArrayNode result = JSON.createArrayNode();
        numbers.forEach(n -> result.add(issue(n)));
        return result;
    }

    private JsonNode field(String id) {
        for (JsonNode f : fields) {
            if (f.path("id").asText().equals(id)) {
                return f;
            }
        }
        throw new IllegalStateException(id);
    }

    private JsonNode fieldByName(String name) {
        for (JsonNode f : fields) {
            if (f.path("name").asText().equals(name)) {
                return f;
            }
        }
        throw new IllegalStateException(name);
    }

    private static String option(JsonNode field, String id) {
        for (JsonNode o : field.path("options")) {
            if (o.path("id").asText().equals(id)) {
                return o.path("name").asText();
            }
        }
        throw new IllegalStateException(id);
    }

    private void respond(HttpExchange ex, int status, JsonNode body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
