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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** T5.2: числа на странице демо совпадают с {@code rating.json}; внешних загрузок нет; нет необязательных входов — NOT RUN. */
class DemoTest {

    @TempDir
    Path tmp;

    private Path measure(JsonNode rating) throws IOException {
        Path dir = Files.createDirectories(tmp.resolve("measure"));
        Files.writeString(dir.resolve("rating.json"), rating.toString(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("golden-demo.md"), "## Сводка\n\n| Статус | Фактов |\n|---|---|\n| FOUND | 5 |\n| MISSING | 1 |\n| Всего | 6 |\n",
                StandardCharsets.UTF_8);
        return dir;
    }

    @Test
    void pageNumbersEqualRatingJson() throws IOException {
        JsonNode rating = RankingTest.rating(2);
        Demo.Result r = Demo.run(measure(rating), tmp.resolve("out"), null);
        String html = Files.readString(tmp.resolve("out/index.html"), StandardCharsets.UTF_8);
        assertTrue(html.contains("data-n=\"commit\">" + rating.path("commit").asText() + "<"));
        int seen = 0;
        for (JsonNode c : rating.path("candidates")) {
            String name = Demo.esc(c.path("candidate").asText());
            Matcher m = Pattern.compile("data-score=\"" + Pattern.quote(name) + "\">([0-9.]+)<").matcher(html);
            assertTrue(m.find(), name);
            assertEquals(c.path("score").asDouble(), Double.parseDouble(m.group(1)), 1e-12);
            seen++;
        }
        assertEquals(rating.path("candidates").size(), seen);
        // классов на карте: сумма по кандидатам и неранжированным кускам (карты рядом нет)
        int classes = 0;
        for (JsonNode c : rating.path("candidates")) {
            classes += c.path("classes").asInt();
        }
        for (JsonNode c : rating.path("not_ranked")) {
            classes += c.path("classes").asInt();
        }
        assertTrue(html.contains("data-n=\"classes\">" + classes + "<"), html);
        // эталон 5 из 6 — FAIL, число найденных на странице
        assertTrue(html.contains("data-n=\"golden-found-demo\">5<"));
        assertEquals(Demo.Status.FAIL, r.steps().get(1).status());
        assertTrue(Files.readString(tmp.resolve("out/summary.md")).contains("| 3. Рейтинг кандидатов | ✔ PASS |"));
    }

    @Test
    void noExternalLoads() throws IOException {
        String html = Demo.build(measure(RankingTest.rating(2)), null).html();
        for (String banned : new String[] { "<script", "<link", "<img", "<iframe", "src=", "url(", "@import" }) {
            assertFalse(html.contains(banned), banned);
        }
        // любая внешняя ссылка — только как <a href>
        Matcher m = Pattern.compile("https?://").matcher(html);
        int links = 0;
        while (m.find()) {
            assertTrue(html.substring(Math.max(0, m.start() - 9), m.start()).endsWith("<a href=\""), html.substring(Math.max(0, m.start() - 40), m.end() + 20));
            links++;
        }
        assertEquals(2, links);
        assertTrue(html.contains("<svg viewBox"));
    }

    @Test
    void missingOptionalInputsAreNotRun() throws IOException {
        Path measure = measure(RankingTest.rating(2));
        Path empty = Files.createDirectories(tmp.resolve("empty"));
        for (Path extra : new Path[] { null, empty }) {
            Demo.Result r = Demo.build(measure, extra);
            assertEquals(8, r.steps().size());
            assertEquals(Demo.Status.NOT_RUN, r.steps().get(4).status());
            assertEquals(Demo.Status.NOT_RUN, r.steps().get(6).status());
            assertEquals(Demo.Status.NOT_RUN, r.steps().get(7).status());
            assertTrue(r.html().contains("Стенд ещё не запускался"));
        }
    }

    @Test
    void presentOptionalInputsAreShown() throws IOException {
        Path extra = Files.createDirectories(tmp.resolve("extra"));
        Files.writeString(extra.resolve("result.json"), "{\"status\": \"FAIL\", \"conclusion\": \"neutral\"}");
        Files.writeString(extra.resolve("coupling.json"), "{\"before\": 12, \"after\": 3}");
        Files.writeString(extra.resolve("diff.json"), "{\"status\": \"PASS\", \"requests\": 40}");
        Demo.Result r = Demo.build(measure(RankingTest.rating(2)), extra);
        assertEquals(Demo.Status.FAIL, r.steps().get(4).status());
        assertTrue(r.html().contains("data-n=\"pr-check\">FAIL<"));
        assertEquals(Demo.Status.PASS, r.steps().get(6).status());
        assertTrue(r.html().contains("<code>after</code></td><td>3<"));
        assertEquals(Demo.Status.PASS, r.steps().get(7).status());
    }
}
