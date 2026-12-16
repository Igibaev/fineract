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
    record RemoteField(String id, String type, Map<String, String> options) {}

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
    private static final String CREATE_FIELD = """
            mutation($input: CreateProjectV2FieldInput!) {
              createProjectV2Field(input: $input) { projectV2Field { ... on ProjectV2FieldCommon { id } } }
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

    // --- общее -------------------------------------------------------------------------------------------------

    private JsonNode project() throws IOException {
        return project(github, config);
    }

    static JsonNode project(GitHub github, Config config) throws IOException {
        JsonNode project = github.graphql("read project", PROJECT,
                JSON.createObjectNode().put("login", config.owner()).put("number", config.project())).path("user").path("projectV2");
        if (project.isMissingNode() || project.isNull()) {
            throw new GitHub.Failure("project " + config.owner() + "/" + config.project() + " is not visible to the token");
        }
        return project;
    }

    static Map<String, RemoteField> fields(JsonNode project) {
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
