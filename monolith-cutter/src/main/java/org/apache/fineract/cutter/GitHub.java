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
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Вызовы GitHub для доски. Проекты пишутся через GraphQL токеном проекта, issues — через REST токеном репозитория.
 * Токены приходят только из переменных окружения и не попадают ни в сообщения об ошибках, ни в журнал.
 */
public final class GitHub {

    /** Ошибка обращения к GitHub; текст безопасно печатать. */
    public static final class Failure extends IOException {

        private static final long serialVersionUID = 1L;

        public Failure(String message) {
            super(message);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final String apiUrl;
    private final String projectToken;
    private final String issuesToken;
    private int writes;
    private java.time.Instant lastDate;

    public GitHub(String apiUrl, String projectToken, String issuesToken) {
        this.apiUrl = apiUrl.endsWith("/") ? apiUrl.substring(0, apiUrl.length() - 1) : apiUrl;
        this.projectToken = projectToken;
        this.issuesToken = issuesToken;
    }

    /** Время по часам GitHub из заголовка {@code Date} последнего ответа; ответов не было — пусто. */
    public java.util.Optional<java.time.Instant> lastDate() {
        return java.util.Optional.ofNullable(lastDate);
    }

    /** Сколько запросов на запись отправлено. */
    public int writes() {
        return writes;
    }

    public JsonNode graphql(String what, String query, ObjectNode variables) throws IOException {
        if (query.stripLeading().startsWith("mutation")) {
            writes++;
        }
        ObjectNode body = JSON.createObjectNode().put("query", query);
        body.set("variables", variables);
        JsonNode response = send(what, "POST", "/graphql", body, projectToken, "CUTTER_PROJECT_TOKEN");
        if (response.has("errors")) {
            StringBuilder messages = new StringBuilder();
            response.get("errors").forEach(e -> messages.append(messages.isEmpty() ? "" : "; ").append(e.path("message").asText()));
            throw new Failure("GitHub GraphQL refused " + what + ": " + messages);
        }
        return response.path("data");
    }

    public JsonNode rest(String what, String method, String path, JsonNode body) throws IOException {
        if (!method.equals("GET")) {
            writes++;
        }
        return send(what, method, path, body, issuesToken, "GITHUB_TOKEN", REST_VERSION);
    }

    /**
     * REST-запрос к проекту пользователя токеном проекта. Виды проекта есть только в REST и только с версии API
     * {@link #PROJECT_VIEWS_VERSION}.
     */
    public JsonNode projectRest(String what, String method, String path, JsonNode body) throws IOException {
        if (!method.equals("GET")) {
            writes++;
        }
        return send(what, method, path, body, projectToken, "CUTTER_PROJECT_TOKEN", PROJECT_VIEWS_VERSION);
    }

    private static final String REST_VERSION = "2022-11-28";
    static final String PROJECT_VIEWS_VERSION = "2026-03-10";

    private JsonNode send(String what, String method, String path, JsonNode body, String token, String tokenName) throws IOException {
        return send(what, method, path, body, token, tokenName, REST_VERSION);
    }

    private JsonNode send(String what, String method, String path, JsonNode body, String token, String tokenName, String version)
            throws IOException {
        if (token == null || token.isBlank()) {
            throw new Failure(what + ": environment variable " + tokenName + " is empty");
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(apiUrl + path)).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + token).header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", version).header("User-Agent", "monolith-cutter");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        HttpResponse<String> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(what + ": interrupted");
        } catch (IOException e) {
            throw new Failure(what + ": no answer from " + apiUrl + " (" + e.getClass().getSimpleName() + ")");
        }
        response.headers().firstValue("date").ifPresent(d -> {
            try {
                lastDate = java.time.ZonedDateTime.parse(d, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            } catch (java.time.format.DateTimeParseException e) {
                // без времени GitHub застревание по таймеру не считается: вызывающий получит пустое lastDate
            }
        });
        int status = response.statusCode();
        if (status == 401) {
            throw new Failure(what + ": GitHub answered 401, the token in " + tokenName + " is missing, expired or revoked");
        }
        if (status == 403 || status == 404) {
            throw new Failure(what + ": GitHub answered " + status + ", the token in " + tokenName
                    + " has no access to this resource (for user projects: a classic token with the 'project' scope),"
                    + " or the request rate limit is exceeded");
        }
        if (status >= 300) {
            String message = "";
            try {
                message = JSON.readTree(response.body()).path("message").asText("");
            } catch (IOException e) {
                // тело не JSON: хватит кода ответа
            }
            throw new Failure(what + ": GitHub answered " + status + (message.isEmpty() ? "" : " (" + message + ")"));
        }
        return response.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(response.body());
    }
}
