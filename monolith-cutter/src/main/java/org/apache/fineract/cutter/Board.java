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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Поля доски GitHub Projects: {@code setup} создаёт недостающие поля из конфигурации. Карточки ведёт {@link BoardSync}.
 * Повторный запуск ничего не пишет. В режиме dry-run запросы на запись не отправляются.
 */
public final class Board {

    public record Field(String name, String type, List<String> options) {}

    public record Service(String name, String title, String boundary, Map<String, String> values) {}

    /** Сортировка вида: поле и направление {@code asc} или {@code desc}. */
    public record Sort(String field, String direction) {}

    /**
     * Вид доски из таблицы «Виды доски» ТЗ. Поля называются по имени, как на доске; встроенные — {@code Title},
     * {@code Assignees}. Встроенного {@code Status} в видах нет: статус системы — поле «Статус».
     */
    public record View(String name, String layout, String filter, String groupBy, String columnsBy, List<String> fields, List<Sort> sortBy) {}

    public record Config(String owner, int project, String repo, String branch, String issueAuthor, List<Field> fields,
            List<Service> services, List<BoardPlan.Step> steps, int lookahead, boolean agentsEnabled, List<View> views) {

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
            List<View> views = new ArrayList<>();
            for (JsonNode v : root.path("views")) {
                List<String> shown = new ArrayList<>();
                v.path("fields").forEach(f -> shown.add(f.asText()));
                List<Sort> sort = new ArrayList<>();
                v.path("sort_by").forEach(o -> sort.add(new Sort(o.path("field").asText(), o.path("direction").asText("asc"))));
                views.add(new View(v.path("name").asText(), v.path("layout").asText("table"), text(v, "filter"), text(v, "group_by"),
                        text(v, "columns_by"), List.copyOf(shown), List.copyOf(sort)));
            }
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < steps.size(); i++) {
                labels.add(BoardPlan.stepLabel(i + 1, steps.get(i).name()));
            }
            fields.stream().filter(f -> f.name().equals(BoardPlan.STEP) && !steps.isEmpty() && !f.options().equals(labels)).findFirst()
                    .ifPresent(f -> {
                        throw new IllegalArgumentException("field '" + BoardPlan.STEP + "' options must be " + labels + " (path.steps), got "
                                + f.options());
                    });
            return new Config(root.path("owner").asText(), root.path("project").asInt(), root.path("repo").asText(),
                    root.path("branch").asText("develop"), root.path("issue_author").asText(), List.copyOf(fields), List.copyOf(services),
                    List.copyOf(steps), root.path("path").path("lookahead").asInt(3), root.path("path").path("agents_enabled").asBoolean(false),
                    List.copyOf(views));
        }

        private static String text(JsonNode node, String name) {
            JsonNode value = node.path(name);
            return value.isMissingNode() || value.isNull() || value.asText().isBlank() ? null : value.asText();
        }
    }

    /** Поле проекта на GitHub: идентификатор, тип и варианты выбора по имени. */
    record RemoteField(String id, String type, Map<String, String> options, long databaseId) {}

    private static final String RULE = "board-sync/1";
    private static final String PROJECT = """
            query($login: String!, $number: Int!) {
              user(login: $login) {
                databaseId
                projectV2(number: $number) {
                  id
                  fields(first: 100) {
                    nodes {
                      ... on ProjectV2FieldCommon { id databaseId name dataType }
                      ... on ProjectV2SingleSelectField { options { id name } }
                    }
                  }
                  views(first: 50) { nodes { name } }
                }
              }
            }""";
    private static final String CREATE_FIELD = """
            mutation($input: CreateProjectV2FieldInput!) {
              createProjectV2Field(input: $input) { projectV2Field { ... on ProjectV2FieldCommon { id } } }
            }""";

    private static final String UPDATE_FIELD = """
            mutation($input: UpdateProjectV2FieldInput!) {
              updateProjectV2Field(input: $input) { projectV2Field { ... on ProjectV2FieldCommon { id } } }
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

    // --- setup -------------------------------------------------------------------------------------------------

    public void setup() throws IOException {
        JsonNode owner = owner(github, config);
        JsonNode project = owner.path("projectV2");
        Map<String, RemoteField> remote = fields(project);
        int before = planned;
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
                    // Варианты заменяются целиком списком из конфига: поле принадлежит системе. Значения карточек с убранными
                    // вариантами GitHub очищает, следующий sync ставит их заново по плану.
                    List<String> removed = existing.options().keySet().stream().filter(o -> !field.options().contains(o)).toList();
                    ObjectNode input = JSON.createObjectNode().put("fieldId", existing.id());
                    ArrayNode options = input.putArray("singleSelectOptions");
                    field.options().forEach(o -> options.addObject().put("name", o).put("color", "GRAY").put("description", ""));
                    write("update_field", "project field '" + field.name() + "' options " + field.options() + ", removed " + removed,
                            () -> github.graphql("update field " + field.name(), UPDATE_FIELD, wrap(input)));
                }
            }
        }
        if (apply && planned > before) {
            // у новых полей появились номера: виды ссылаются на поля по номеру
            owner = owner(github, config);
            project = owner.path("projectV2");
            remote = fields(project);
        }
        views(project, remote, owner.path("databaseId").asLong());
    }

    /** Сколько видов не удалось создать в этом запуске (apply). */
    public int viewsFailed() {
        return viewsFailed;
    }

    private int viewsFailed;
    private int viewsPlanned;

    /** Сколько видов запланировано (dry-run) или создано (apply). В {@link #planned()} не входят. */
    public int viewsPlanned() {
        return viewsPlanned;
    }

    /**
     * Недостающие виды по имени. Существующие не меняются: владелец мог настроить их руками. Отказ API на вид не
     * останавливает setup: поля и карточки важнее, а вид делается руками по docs/procedures/board-views.md.
     */
    private void views(JsonNode project, Map<String, RemoteField> remote, long userId) throws IOException {
        java.util.Set<String> existing = new java.util.HashSet<>();
        project.path("views").path("nodes").forEach(v -> existing.add(v.path("name").asText()));
        for (View view : config.views()) {
            if (existing.contains(view.name())) {
                continue;
            }
            ObjectNode body = viewBody(view, remote);
            try {
                write("create_view", "project view '" + view.name() + "' " + JSON.writeValueAsString(body), () -> createView(view, body, userId));
                viewsPlanned++;
            } catch (GitHub.Failure e) {
                viewsFailed++;
                out.println("WARN project view '" + view.name() + "' is not created: " + e.getMessage()
                        + "; create it by hand: monolith-cutter/docs/procedures/board-views.md");
            } finally {
                planned--; // виды считаются отдельно: без них повторная проверка не краснеет, если вид делается руками
            }
        }
    }

    /**
     * Документация называет параметр пути {@code user_id}, но GitHub в своём коде (github/gh-aw, update_project.cjs)
     * подставляет туда логин. Номер пользователя дал 404 на первом apply (run 49727488693), поэтому сначала логин,
     * на 404 — номер.
     */
    private JsonNode createView(View view, ObjectNode body, long userId) throws IOException {
        String tail = "/projectsV2/" + config.project() + "/views";
        try {
            return github.projectRest("create view " + view.name() + " at /users/" + config.owner() + tail, "POST",
                    "/users/" + config.owner() + tail, body);
        } catch (GitHub.Failure byLogin) {
            if (!byLogin.getMessage().contains("answered 404")) {
                throw byLogin;
            }
            return github.projectRest("create view " + view.name() + " at /users/" + userId + tail, "POST", "/users/" + userId + tail,
                    body);
        }
    }

    /** Тело запроса на вид. Поле, которого на доске ещё нет (только в dry-run), идёт номером 0. */
    static ObjectNode viewBody(View view, Map<String, RemoteField> remote) {
        ObjectNode body = JSON.createObjectNode().put("name", view.name()).put("layout", view.layout());
        if (view.filter() != null) {
            body.put("filter", view.filter());
        }
        if (!view.fields().isEmpty() && !view.layout().equals("roadmap")) {
            ArrayNode visible = body.putArray("visible_fields");
            view.fields().forEach(f -> visible.add(fieldNumber(remote, f)));
        }
        if (!view.sortBy().isEmpty()) {
            ArrayNode sort = body.putArray("sort_by");
            view.sortBy().forEach(o -> sort.addArray().add(fieldNumber(remote, o.field())).add(o.direction()));
        }
        if (view.groupBy() != null) {
            body.putArray("group_by").add(fieldNumber(remote, view.groupBy()));
        }
        if (view.columnsBy() != null) {
            body.putArray("vertical_group_by").add(fieldNumber(remote, view.columnsBy()));
        }
        return body;
    }

    private static long fieldNumber(Map<String, RemoteField> remote, String name) {
        RemoteField field = remote.get(name);
        return field == null ? 0 : field.databaseId();
    }


    private static String optionsText(Field field) {
        return field.options().isEmpty() ? "" : " " + field.options();
    }

    // --- общее -------------------------------------------------------------------------------------------------

    static JsonNode project(GitHub github, Config config) throws IOException {
        return owner(github, config).path("projectV2");
    }

    /** Владелец проекта с номером пользователя ({@code databaseId}) и самим проектом ({@code projectV2}). */
    static JsonNode owner(GitHub github, Config config) throws IOException {
        JsonNode user = github.graphql("read project", PROJECT,
                JSON.createObjectNode().put("login", config.owner()).put("number", config.project())).path("user");
        JsonNode project = user.path("projectV2");
        if (project.isMissingNode() || project.isNull()) {
            throw new GitHub.Failure("project " + config.owner() + "/" + config.project() + " is not visible to the token");
        }
        return user;
    }

    static Map<String, RemoteField> fields(JsonNode project) {
        Map<String, RemoteField> result = new LinkedHashMap<>();
        for (JsonNode field : project.path("fields").path("nodes")) {
            Map<String, String> options = new LinkedHashMap<>();
            field.path("options").forEach(o -> options.put(o.path("name").asText(), o.path("id").asText()));
            result.put(field.path("name").asText(),
                    new RemoteField(field.path("id").asText(), field.path("dataType").asText(), options, field.path("databaseId").asLong()));
        }
        return result;
    }

    private static ObjectNode wrap(ObjectNode input) {
        ObjectNode variables = JSON.createObjectNode();
        variables.set("input", input);
        return variables;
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
