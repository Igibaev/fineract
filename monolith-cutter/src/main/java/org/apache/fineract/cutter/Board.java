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
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Синхронизация с доской GitHub Projects. Состояние только на GitHub: карточка сервиса находится по скрытому маркеру в
 * теле issue. {@code setup} создаёт недостающие поля, {@code sync} — карточку сервиса с полями. Повторный запуск на тех же
 * входах ничего не пишет. В режиме dry-run запросы на запись не отправляются.
 */
public final class Board {

    public record Field(String name, String type, List<String> options) {}

    public record Service(String name, String title, String boundary, Map<String, String> values) {}

    public record Config(String owner, int project, String repo, String branch, String issueAuthor, List<Field> fields,
            List<Service> services, List<BoardPlan.Step> steps, int lookahead, boolean agentsEnabled) {

        public static Config read(Path file) throws IOException {
            JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(file.toFile());
            List<Field> fields = new ArrayList<>();
            for (JsonNode f : root.path("fields")) {
                List<String> options = new ArrayList<>();
                f.path("options").forEach(o -> options.add(o.asText()));
                fields.add(new Field(f.path("name").asText(), f.path("type").asText(), List.copyOf(options)));
            }
            List<Service> services = new ArrayList<>();
            for (JsonNode s : root.path("services")) {
                Map<String, String> values = new LinkedHashMap<>();
                s.path("values").fields().forEachRemaining(e -> values.put(e.getKey(), e.getValue().asText()));
                services.add(new Service(s.path("name").asText(), s.path("title").asText(), s.path("boundary").asText(), values));
            }
            List<BoardPlan.Step> steps = new ArrayList<>();
            root.path("path").path("steps").forEach(s -> steps.add(new BoardPlan.Step(s.path("name").asText(), s.path("executor").asText())));
            return new Config(root.path("owner").asText(), root.path("project").asInt(), root.path("repo").asText(),
                    root.path("branch").asText("develop"), root.path("issue_author").asText(), List.copyOf(fields), List.copyOf(services),
                    List.copyOf(steps), root.path("path").path("lookahead").asInt(3), root.path("path").path("agents_enabled").asBoolean(false));
        }
    }

    /** Поле проекта на GitHub: идентификатор, тип и варианты выбора по имени. */
    private record RemoteField(String id, String type, Map<String, String> options) {}

    private static final String RULE = "board-sync/1";
    private static final String PROJECT = """
            query($login: String!, $number: Int!) {
              user(login: $login) {
                projectV2(number: $number) {
                  id
                  fields(first: 100) {
                    nodes {
                      ... on ProjectV2FieldCommon { id name dataType }
                      ... on ProjectV2SingleSelectField { options { id name } }
                    }
                  }
                }
              }
            }""";
    private static final String ITEMS = """
            query($issue: ID!) {
              node(id: $issue) {
                ... on Issue {
                  projectItems(first: 100) {
                    nodes {
                      id
                      project { id }
                      fieldValues(first: 100) {
                        nodes {
                          ... on ProjectV2ItemFieldSingleSelectValue { name field { ... on ProjectV2FieldCommon { name } } }
                          ... on ProjectV2ItemFieldTextValue { text field { ... on ProjectV2FieldCommon { name } } }
                          ... on ProjectV2ItemFieldNumberValue { number field { ... on ProjectV2FieldCommon { name } } }
                        }
                      }
                    }
                  }
                }
              }
            }""";
    private static final String CREATE_FIELD = """
            mutation($input: CreateProjectV2FieldInput!) {
              createProjectV2Field(input: $input) { projectV2Field { ... on ProjectV2FieldCommon { id } } }
            }""";
    private static final String ADD_ITEM = """
            mutation($input: AddProjectV2ItemByIdInput!) {
              addProjectV2ItemById(input: $input) { item { id } }
            }""";
    private static final String SET_FIELD = """
            mutation($input: UpdateProjectV2ItemFieldValueInput!) {
              updateProjectV2ItemFieldValue(input: $input) { projectV2Item { id } }
            }""";

    private static final ObjectMapper JSON = new ObjectMapper();
    private final Config config;
    private final GitHub github;
    private final boolean apply;
    private final Path journal;
    private final PrintStream out;
    private final String runId;
    private final String actor;
    private int planned;

    public Board(Config config, GitHub github, boolean apply, Path journal, PrintStream out, String runId, String actor) {
        this.config = config;
        this.github = github;
        this.apply = apply;
        this.journal = journal;
        this.out = out;
        this.runId = runId;
        this.actor = actor;
    }

    /** Сколько записей запланировано (dry-run) или выполнено (apply) за этот запуск. */
    public int planned() {
        return planned;
    }

    public static String marker(String service) {
        return "<!-- cutter:service=" + service + " -->";
    }

    // --- setup -------------------------------------------------------------------------------------------------

    public void setup() throws IOException {
        JsonNode project = project();
        Map<String, RemoteField> remote = fields(project);
        for (Field field : config.fields()) {
            RemoteField existing = remote.get(field.name());
            if (existing == null) {
                ObjectNode input = JSON.createObjectNode().put("projectId", project.path("id").asText()).put("dataType", field.type())
                        .put("name", field.name());
                if (field.type().equals("SINGLE_SELECT")) {
                    ArrayNode options = input.putArray("singleSelectOptions");
                    field.options().forEach(o -> options.addObject().put("name", o).put("color", "GRAY").put("description", ""));
                }
                write("create_field", "project field '" + field.name() + "' " + field.type() + optionsText(field),
                        () -> github.graphql("create field " + field.name(), CREATE_FIELD, wrap(input)));
            } else if (!existing.type().equals(field.type())) {
                throw new GitHub.Failure("project field '" + field.name() + "' exists with type " + existing.type() + ", expected "
                        + field.type() + ": rename or delete it on the board, setup does not change existing fields");
            } else {
                List<String> missing = field.options().stream().filter(o -> !existing.options().containsKey(o)).toList();
                if (!missing.isEmpty()) {
                    out.println("WARN project field '" + field.name() + "' lacks options " + missing + ": setup does not change existing fields");
                }
            }
        }
    }

    private static String optionsText(Field field) {
        return field.options().isEmpty() ? "" : " " + field.options();
    }

    // --- sync --------------------------------------------------------------------------------------------------

    /** Карточка каждого сервиса: issue с маркером, элемент проекта и значения полей. */
    public void sync(Map<String, String> bodies) throws IOException {
        JsonNode project = project();
        Map<String, RemoteField> remote = fields(project);
        String projectId = project.path("id").asText();
        for (Service service : config.services()) {
            String body = marker(service.name()) + "\n\n" + bodies.get(service.name()) + "\n\nФайл границы: https://github.com/"
                    + config.repo() + "/blob/" + config.branch() + "/" + service.boundary() + "\n";
            Optional<JsonNode> issue = findIssue(service.name());
            String issueNodeId;
            if (issue.isEmpty()) {
                ObjectNode create = JSON.createObjectNode().put("title", service.title()).put("body", body);
                JsonNode created = write("create_issue", "issue '" + service.title() + "' in " + config.repo(),
                        () -> github.rest("create issue", "POST", "/repos/" + config.repo() + "/issues", create));
                issueNodeId = created == null ? null : created.path("node_id").asText();
            } else {
                JsonNode existing = issue.get();
                if (!existing.path("title").asText().equals(service.title()) || !normalize(existing.path("body").asText()).equals(normalize(body))) {
                    ObjectNode update = JSON.createObjectNode().put("title", service.title()).put("body", body);
                    String number = existing.path("number").asText();
                    write("update_issue", "issue #" + number + " title and body",
                            () -> github.rest("update issue", "PATCH", "/repos/" + config.repo() + "/issues/" + number, update));
                }
                issueNodeId = existing.path("node_id").asText();
            }
            item(service, projectId, remote, issueNodeId);
        }
    }

    private void item(Service service, String projectId, Map<String, RemoteField> remote, String issueNodeId) throws IOException {
        String itemId = null;
        Map<String, String> current = new LinkedHashMap<>();
        if (issueNodeId != null) {
            JsonNode items = github.graphql("read project items of the issue", ITEMS,
                    JSON.createObjectNode().put("issue", issueNodeId)).path("node").path("projectItems").path("nodes");
            for (JsonNode item : items) {
                if (item.path("project").path("id").asText().equals(projectId)) {
                    itemId = item.path("id").asText();
                    for (JsonNode value : item.path("fieldValues").path("nodes")) {
                        String name = value.path("field").path("name").asText();
                        if (value.has("name")) {
                            current.put(name, value.get("name").asText());
                        } else if (value.has("text")) {
                            current.put(name, value.get("text").asText());
                        } else if (value.has("number")) {
                            current.put(name, value.get("number").asText());
                        }
                    }
                }
            }
        }
        if (itemId == null) {
            ObjectNode input = JSON.createObjectNode().put("projectId", projectId).put("contentId", issueNodeId);
            JsonNode added = write("add_item", "issue of service '" + service.name() + "' to project " + config.owner() + "/" + config.project(),
                    () -> github.graphql("add issue to project", ADD_ITEM, wrap(input)));
            itemId = added == null ? null : added.path("addProjectV2ItemById").path("item").path("id").asText();
        }
        for (Map.Entry<String, String> wanted : service.values().entrySet()) {
            if (same(current.get(wanted.getKey()), wanted.getValue())) {
                continue;
            }
            RemoteField field = remote.get(wanted.getKey());
            String resource = "field '" + wanted.getKey() + "' = '" + wanted.getValue() + "' on the card of '" + service.name() + "'";
            if (field == null && apply) {
                throw new GitHub.Failure("project field '" + wanted.getKey() + "' does not exist: run 'board setup' first");
            }
            ObjectNode input = JSON.createObjectNode().put("projectId", projectId).put("itemId", itemId)
                    .put("fieldId", field == null ? null : field.id());
            ObjectNode value = input.putObject("value");
            if (field != null && field.type().equals("SINGLE_SELECT")) {
                String option = field.options().get(wanted.getValue());
                if (option == null) {
                    throw new GitHub.Failure("project field '" + wanted.getKey() + "' has no option '" + wanted.getValue() + "'");
                }
                value.put("singleSelectOptionId", option);
            } else if (field != null && field.type().equals("NUMBER")) {
                value.put("number", Double.parseDouble(wanted.getValue()));
            } else {
                value.put("text", wanted.getValue());
            }
            write("set_field", resource + (field == null ? " (field is created by setup)" : ""),
                    () -> github.graphql("set field " + wanted.getKey(), SET_FIELD, wrap(input)));
        }
    }

    private static boolean same(String current, String wanted) {
        if (current == null) {
            return false;
        }
        try {
            return current.equals(wanted) || Double.parseDouble(current) == Double.parseDouble(wanted);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Карточка сервиса: самая старая issue автора из конфигурации с маркером. Репозиторий публичный, поэтому чужая issue
     * с тем же маркером не считается: иначе её перезаписал бы sync.
     */
    private Optional<JsonNode> findIssue(String service) throws IOException {
        if (config.issueAuthor().isBlank()) {
            throw new GitHub.Failure("board config needs issue_author: the only author whose issues sync may change");
        }
        String marker = marker(service);
        String creator = URLEncoder.encode(config.issueAuthor(), StandardCharsets.UTF_8);
        for (int page = 1;; page++) {
            JsonNode issues = github.rest("list issues", "GET", "/repos/" + config.repo() + "/issues?state=all&creator=" + creator
                    + "&sort=created&direction=asc&per_page=100&page=" + page, null);
            for (JsonNode issue : issues) {
                if (!issue.has("pull_request") && issue.path("user").path("login").asText().equals(config.issueAuthor())
                        && issue.path("body").asText().contains(marker)) {
                    return Optional.of(issue);
                }
            }
            if (issues.size() < 100) {
                return Optional.empty();
            }
        }
    }

    // --- общее -------------------------------------------------------------------------------------------------

    private JsonNode project() throws IOException {
        JsonNode project = github.graphql("read project", PROJECT,
                JSON.createObjectNode().put("login", config.owner()).put("number", config.project())).path("user").path("projectV2");
        if (project.isMissingNode() || project.isNull()) {
            throw new GitHub.Failure("project " + config.owner() + "/" + config.project() + " is not visible to the token");
        }
        return project;
    }

    private static Map<String, RemoteField> fields(JsonNode project) {
        Map<String, RemoteField> result = new LinkedHashMap<>();
        for (JsonNode field : project.path("fields").path("nodes")) {
            Map<String, String> options = new LinkedHashMap<>();
            field.path("options").forEach(o -> options.put(o.path("name").asText(), o.path("id").asText()));
            result.put(field.path("name").asText(), new RemoteField(field.path("id").asText(), field.path("dataType").asText(), options));
        }
        return result;
    }

    private static ObjectNode wrap(ObjectNode input) {
        ObjectNode variables = JSON.createObjectNode();
        variables.set("input", input);
        return variables;
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").strip();
    }

    private interface Call {
        JsonNode run() throws IOException;
    }

    /** Одна запись: в dry-run — только план, в apply — вызов. Обе — строкой в журнал. */
    private JsonNode write(String action, String resource, Call call) throws IOException {
        planned++;
        out.println((apply ? "APPLY " : "PLAN ") + action + " " + resource);
        if (!apply) {
            journal(action, resource, "not executed");
            return null;
        }
        try {
            JsonNode result = call.run();
            journal(action, resource, "ok");
            return result;
        } catch (IOException e) {
            journal(action, resource, "error: " + e.getMessage());
            throw e;
        }
    }

    private void journal(String action, String resource, String result) throws IOException {
        if (journal == null) {
            return;
        }
        ObjectNode line = JSON.createObjectNode().put("time", Instant.now().toString()).put("run_id", runId).put("actor", actor)
                .put("action", action).put("resource", resource).put("decision", apply ? "apply" : "dry-run").put("rule", RULE)
                .put("result", result);
        if (journal.toAbsolutePath().getParent() != null) {
            Files.createDirectories(journal.toAbsolutePath().getParent());
        }
        Files.writeString(journal, JSON.writeValueAsString(line) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }
}
