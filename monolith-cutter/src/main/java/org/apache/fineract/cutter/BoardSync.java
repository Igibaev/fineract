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
import java.io.PrintStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.fineract.cutter.BoardPlan.Action;
import org.apache.fineract.cutter.BoardPlan.Card;
import org.apache.fineract.cutter.BoardPlan.Event;

/**
 * Синхронизация доски с GitHub (срез 4, 4б): читает доску в {@link Card}, считает план {@link BoardPlan#plan} и выполняет
 * его. Состояние только на GitHub: карточка — issue автора {@code issue_author} с маркером сервиса или шага. Время для
 * застревания — заголовок {@code Date} ответа GitHub, не часы системы. В dry-run ничего не пишется; каждое действие —
 * строка журнала JSONL (Д17), токены в журнал не попадают.
 */
public final class BoardSync {

    private static final Pattern MARKER = Pattern.compile("<!-- cutter:service=([A-Za-z0-9_.-]+)(?:;step=(\\d+))? -->");
    private static final String RULE = "board-sync/2";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ITEMS = """
            query($login: String!, $number: Int!, $cursor: String) {
              user(login: $login) {
                projectV2(number: $number) {
                  items(first: 100, after: $cursor) {
                    pageInfo { hasNextPage endCursor }
                    nodes {
                      id
                      content { ... on Issue { number repository { nameWithOwner } } }
                      fieldValues(first: 50) {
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
    private static final String ADD_ITEM = """
            mutation($input: AddProjectV2ItemByIdInput!) {
              addProjectV2ItemById(input: $input) { item { id } }
            }""";
    private static final String SET_FIELD = """
            mutation($input: UpdateProjectV2ItemFieldValueInput!) {
              updateProjectV2ItemFieldValue(input: $input) { projectV2Item { id } }
            }""";
    private static final String CLEAR_FIELD = """
            mutation($input: ClearProjectV2ItemFieldValueInput!) {
              clearProjectV2ItemFieldValue(input: $input) { projectV2Item { id } }
            }""";

    /** Что известно об issue карточки на GitHub, кроме модели: номер, REST id, узел GraphQL, элемент проекта. */
    private record Ids(int number, long id, String nodeId, String itemId) {}

    private final Board.Config config;
    private final GitHub github;
    private final boolean apply;
    private final Path journal;
    private final PrintStream out;
    private final String runId;
    private final String actor;
    private final Map<String, Ids> ids = new LinkedHashMap<>();
    private final List<String> summary = new ArrayList<>();
    private String projectId;
    private Map<String, Board.RemoteField> fields;
    private int writes;

    public BoardSync(Board.Config config, GitHub github, boolean apply, Path journal, PrintStream out, String runId, String actor) {
        this.config = config;
        this.github = github;
        this.apply = apply;
        this.journal = journal;
        this.out = out;
        this.runId = runId;
        this.actor = actor;
    }

    public int writes() {
        return writes;
    }

    /** Строки сводки для job summary: что создано, сдвинуто, застряло. */
    public List<String> summary() {
        return List.copyOf(summary);
    }

    /** Один запуск: прочитать доску, посчитать план, выполнить (или показать в dry-run). Возвращает план. */
    public List<Action> run(BoardPlan.Desired desired, Stuck.Rules rules) throws IOException {
        Map<String, Card> board = read();
        Instant now = github.lastDate().orElseThrow(() -> new GitHub.Failure("GitHub answered without a Date header: no time source"));
        List<Action> plan = BoardPlan.plan(desired, board, now, rules);
        for (Action action : plan) {
            execute(action);
        }
        summarize(plan);
        return plan;
    }

    // --- чтение ------------------------------------------------------------------------------------------------

    Map<String, Card> read() throws IOException {
        JsonNode project = Board.project(github, config);
        projectId = project.path("id").asText();
        fields = Board.fields(project);
        Map<Integer, Map<String, String>> values = new TreeMap<>();
        Map<Integer, String> items = new TreeMap<>();
        String cursor = null;
        do {
            ObjectNode variables = JSON.createObjectNode().put("login", config.owner()).put("number", config.project()).put("cursor", cursor);
            JsonNode page = github.graphql("read project items", ITEMS, variables).path("user").path("projectV2").path("items");
            for (JsonNode item : page.path("nodes")) {
                JsonNode content = item.path("content");
                if (!content.has("number") || !config.repo().equalsIgnoreCase(content.path("repository").path("nameWithOwner").asText())) {
                    continue;
                }
                int number = content.path("number").asInt();
                items.put(number, item.path("id").asText());
                Map<String, String> v = new LinkedHashMap<>();
                for (JsonNode value : item.path("fieldValues").path("nodes")) {
                    String name = value.path("field").path("name").asText();
                    if (value.has("name")) {
                        v.put(name, value.get("name").asText());
                    } else if (value.has("text")) {
                        v.put(name, value.get("text").asText());
                    } else if (value.has("number")) {
                        v.put(name, BoardPlan.number(value.get("number").asDouble()));
                    }
                }
                values.put(number, v);
            }
            cursor = page.path("pageInfo").path("hasNextPage").asBoolean() ? page.path("pageInfo").path("endCursor").asText() : null;
        } while (cursor != null);

        Map<String, Card> board = new LinkedHashMap<>();
        for (JsonNode issue : issues()) {
            Matcher m = MARKER.matcher(issue.path("body").asText());
            if (!m.find()) {
                continue;
            }
            String key = m.group(2) == null ? m.group(1) : BoardPlan.stepKey(m.group(1), Integer.parseInt(m.group(2)));
            if (board.containsKey(key)) {
                continue; // старейшая issue с маркером — карточка; дубли не трогаются
            }
            int number = issue.path("number").asInt();
            ids.put(key, new Ids(number, issue.path("id").asLong(), issue.path("node_id").asText(), items.get(number)));
            board.put(key, card(key, issue, values.getOrDefault(number, Map.of()), m.group(2) == null));
        }
        return board;
    }

    /** Issues автора из конфигурации, старые первыми. Репозиторий публичный: чужие issues с маркером не считаются. */
    private List<JsonNode> issues() throws IOException {
        if (config.issueAuthor().isBlank()) {
            throw new GitHub.Failure("board config needs issue_author: the only author whose issues sync may change");
        }
        String creator = URLEncoder.encode(config.issueAuthor(), StandardCharsets.UTF_8);
        List<JsonNode> result = new ArrayList<>();
        for (int page = 1;; page++) {
            JsonNode list = github.rest("list issues", "GET", "/repos/" + config.repo() + "/issues?state=all&creator=" + creator
                    + "&sort=created&direction=asc&per_page=100&page=" + page, null);
            for (JsonNode issue : list) {
                if (!issue.has("pull_request") && issue.path("user").path("login").asText().equals(config.issueAuthor())) {
                    result.add(issue);
                }
            }
            if (list.size() < 100) {
                return result;
            }
        }
    }

    private Card card(String key, JsonNode issue, Map<String, String> values, boolean service) throws IOException {
        int number = issue.path("number").asInt();
        String base = "/repos/" + config.repo() + "/issues/" + number;
        List<String> assignees = new ArrayList<>();
        issue.path("assignees").forEach(a -> assignees.add(a.path("login").asText()));
        Set<Integer> sub = new LinkedHashSet<>();
        if (service) {
            github.rest("list sub-issues", "GET", base + "/sub_issues?per_page=100", null).forEach(i -> sub.add(i.path("number").asInt()));
        }
        Set<Integer> blockedBy = new LinkedHashSet<>();
        github.rest("list blocked by", "GET", base + "/dependencies/blocked_by?per_page=100", null).forEach(i -> blockedBy.add(i.path("number").asInt()));
        List<Event> events = new ArrayList<>();
        events.add(new Event(Instant.parse(issue.path("created_at").asText()), "created", issue.path("user").path("login").asText(), false, ""));
        StringBuilder texts = new StringBuilder(issue.path("body").asText());
        for (JsonNode c : github.rest("list comments", "GET", base + "/comments?per_page=100", null)) {
            String author = c.path("user").path("login").asText();
            boolean system = author.equals(config.issueAuthor());
            events.add(new Event(Instant.parse(c.path("created_at").asText()), "comment", author, system, c.path("body").asText()));
            if (!system) {
                texts.append('\n').append(c.path("body").asText());
            }
        }
        Optional<BoardPlan.Pr> pr = service ? Optional.empty() : pr(texts.toString(), events);
        return new Card(key, number, issue.path("title").asText(), issue.path("body").asText(), values, assignees, sub, blockedBy, events, pr);
    }

    /** PR карточки — последняя ссылка {@code https://github.com/<repo>/pull/N} в теле или комментариях людей и агента. */
    private Optional<BoardPlan.Pr> pr(String texts, List<Event> events) throws IOException {
        Matcher m = Pattern.compile("https://github\\.com/" + Pattern.quote(config.repo()) + "/pull/(\\d+)", Pattern.CASE_INSENSITIVE).matcher(texts);
        String last = null;
        while (m.find()) {
            last = m.group(1);
        }
        if (last == null) {
            return Optional.empty();
        }
        String base = "/repos/" + config.repo() + "/pulls/" + last;
        JsonNode pull = github.rest("read pull request", "GET", base, null);
        for (JsonNode c : github.rest("list pull request commits", "GET", base + "/commits?per_page=100", null)) {
            events.add(new Event(Instant.parse(c.path("commit").path("committer").path("date").asText()), "commit", c.path("author").path("login").asText(),
                    false, ""));
        }
        Map<String, String> checks = new TreeMap<>();
        Instant lastCheck = null;
        boolean failed = false;
        String sha = pull.path("head").path("sha").asText();
        for (JsonNode run : github.rest("list check runs", "GET", "/repos/" + config.repo() + "/commits/" + sha + "/check-runs?per_page=100", null)
                .path("check_runs")) {
            if (!run.path("completed_at").isTextual()) {
                continue;
            }
            String conclusion = run.path("conclusion").asText();
            checks.put(run.path("name").asText(), conclusion);
            failed |= conclusion.equals("failure");
            Instant at = Instant.parse(run.path("completed_at").asText());
            lastCheck = lastCheck == null || at.isAfter(lastCheck) ? at : lastCheck;
        }
        if (lastCheck != null) {
            events.add(new Event(lastCheck, "check", "github-actions[bot]", false, failed ? "failure" : "success"));
        }
        return Optional.of(new BoardPlan.Pr(Integer.parseInt(last), pull.path("additions").asInt() + pull.path("deletions").asInt(), checks));
    }

    // --- запись ------------------------------------------------------------------------------------------------

    private void execute(Action a) throws IOException {
        writes++;
        out.println((apply ? "APPLY " : "PLAN ") + a);
        if (!apply) {
            journal(a, "not executed");
            return;
        }
        try {
            switch (a.kind()) {
                case "create_issue" -> {
                    JsonNode created = github.rest("create issue", "POST", "/repos/" + config.repo() + "/issues",
                            JSON.createObjectNode().put("title", a.field()).put("body", a.value()));
                    ids.put(a.key(), new Ids(created.path("number").asInt(), created.path("id").asLong(), created.path("node_id").asText(), null));
                    item(a.key());
                }
                case "update_body" -> github.rest("update issue", "PATCH", issue(a.key()),
                        JSON.createObjectNode().put("title", a.field()).put("body", a.value()));
                case "add_sub_issue" -> github.rest("add sub-issue", "POST", issue(a.key()) + "/sub_issues",
                        JSON.createObjectNode().put("sub_issue_id", id(a.other()).id()));
                case "add_blocked_by" -> github.rest("add blocked by", "POST", issue(a.key()) + "/dependencies/blocked_by",
                        JSON.createObjectNode().put("issue_id", id(a.other()).id()));
                case "assign" -> {
                    ObjectNode body = JSON.createObjectNode();
                    body.putArray("assignees").add(a.value());
                    github.rest("assign", "POST", issue(a.key()) + "/assignees", body);
                }
                case "comment" -> github.rest("comment", "POST", issue(a.key()) + "/comments", JSON.createObjectNode().put("body", a.value()));
                case "set_field" -> setField(a);
                default -> throw new GitHub.Failure("unknown action " + a.kind());
            }
            journal(a, "ok");
        } catch (IOException e) {
            journal(a, "error: " + e.getMessage());
            throw e;
        }
    }

    private Ids id(String key) throws GitHub.Failure {
        Ids found = ids.get(key);
        if (found == null) {
            throw new GitHub.Failure("card " + key + " is not on GitHub yet");
        }
        return found;
    }

    private String issue(String key) throws GitHub.Failure {
        return "/repos/" + config.repo() + "/issues/" + id(key).number();
    }

    /** Элемент проекта карточки; нет — добавить issue в проект. */
    private String item(String key) throws IOException {
        Ids found = id(key);
        if (found.itemId() != null) {
            return found.itemId();
        }
        ObjectNode input = JSON.createObjectNode().put("projectId", projectId).put("contentId", found.nodeId());
        String itemId = github.graphql("add issue to project", ADD_ITEM, wrap(input)).path("addProjectV2ItemById").path("item").path("id").asText();
        ids.put(key, new Ids(found.number(), found.id(), found.nodeId(), itemId));
        return itemId;
    }

    private void setField(Action a) throws IOException {
        Board.RemoteField field = fields.get(a.field());
        if (field == null) {
            throw new GitHub.Failure("project field '" + a.field() + "' does not exist: run 'board setup' first");
        }
        ObjectNode input = JSON.createObjectNode().put("projectId", projectId).put("itemId", item(a.key())).put("fieldId", field.id());
        if (a.value().isEmpty()) {
            github.graphql("clear field " + a.field(), CLEAR_FIELD, wrap(input));
            return;
        }
        ObjectNode value = input.putObject("value");
        switch (field.type()) {
            case "SINGLE_SELECT" -> {
                String option = field.options().get(a.value());
                if (option == null) {
                    throw new GitHub.Failure("project field '" + a.field() + "' has no option '" + a.value() + "'");
                }
                value.put("singleSelectOptionId", option);
            }
            case "NUMBER" -> value.put("number", Double.parseDouble(a.value()));
            default -> value.put("text", a.value());
        }
        github.graphql("set field " + a.field(), SET_FIELD, wrap(input));
    }

    private static ObjectNode wrap(ObjectNode input) {
        ObjectNode variables = JSON.createObjectNode();
        variables.set("input", input);
        return variables;
    }

    private void journal(Action a, String result) throws IOException {
        if (journal == null) {
            return;
        }
        ObjectNode line = JSON.createObjectNode().put("time", Instant.now().toString()).put("run_id", runId).put("actor", actor)
                .put("action", a.kind()).put("resource", a.key() + (a.other().isEmpty() ? "" : " -> " + a.other()) + (a.field().isEmpty() ? "" : " [" + a.field() + "]"))
                .put("decision", apply ? "apply" : "dry-run").put("rule", RULE).put("result", result);
        if (journal.toAbsolutePath().getParent() != null) {
            Files.createDirectories(journal.toAbsolutePath().getParent());
        }
        Files.writeString(journal, JSON.writeValueAsString(line) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    // --- сводка ------------------------------------------------------------------------------------------------

    private void summarize(List<Action> plan) {
        List<String> created = new ArrayList<>();
        Set<String> createdKeys = new LinkedHashSet<>();
        plan.stream().filter(a -> a.kind().equals("create_issue")).forEach(a -> createdKeys.add(a.key()));
        List<String> moved = new ArrayList<>();
        List<String> stuck = new ArrayList<>();
        for (Action a : plan) {
            String link = link(a.key());
            switch (a.kind()) {
                case "create_issue" -> created.add(link + " " + a.field());
                case "set_field" -> {
                    if (a.field().equals(BoardPlan.STATUS) && a.value().equals(Stuck.STUCK)) {
                        stuck.add(link);
                    } else if (a.field().equals(BoardPlan.REASON) && !a.value().isEmpty() && !stuck.isEmpty()) {
                        stuck.set(stuck.size() - 1, stuck.get(stuck.size() - 1) + " — " + a.value());
                    } else if ((a.field().equals(BoardPlan.STATUS) || a.field().equals(BoardPlan.STEP)) && !createdKeys.contains(a.key())) {
                        moved.add(link + " " + a.field() + " → " + a.value());
                    }
                }
                default -> { }
            }
        }
        summary.add("### Синхронизация доски" + (apply ? "" : " (dry-run, ничего не записано)"));
        summary.add("");
        summary.add("Карточек создано: " + created.size() + ", сдвинуто: " + moved.size() + ", застряло: " + stuck.size() + ". Записей: " + plan.size() + ".");
        for (List<String> group : List.of(created, moved, stuck)) {
            group.forEach(line -> summary.add("- " + line));
        }
        summary.add("");
        summary.add("Доска: https://github.com/users/" + config.owner() + "/projects/" + config.project());
    }

    private String link(String key) {
        Ids found = ids.get(key);
        return found == null ? "`" + key + "` (будет создана)" : "[#" + found.number() + "](https://github.com/" + config.repo() + "/issues/" + found.number() + ") `" + key + "`";
    }
}
