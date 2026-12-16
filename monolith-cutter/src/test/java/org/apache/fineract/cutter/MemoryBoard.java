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

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.fineract.cutter.BoardPlan.Action;
import org.apache.fineract.cutter.BoardPlan.Card;
import org.apache.fineract.cutter.BoardPlan.Event;

/**
 * Поддельная доска в памяти: применяет действия плана так, как их выполнил бы GitHub. Номера issue раздаются по порядку,
 * комментарий системы становится событием карточки.
 */
final class MemoryBoard {

    final Map<String, Card> cards = new LinkedHashMap<>();
    private int next = 100;

    void apply(List<Action> actions, Instant now) {
        actions.forEach(a -> apply(a, now));
    }

    void apply(Action a, Instant now) {
        Card c = cards.get(a.key());
        switch (a.kind()) {
            case "create_issue" -> cards.put(a.key(), new Card(a.key(), next++, a.field(), a.value(), Map.of(), List.of(), Set.of(), Set.of(),
                    List.of(new Event(now, "created", "github-actions[bot]", false, "")), Optional.empty()));
            case "update_body" -> put(new Card(c.key(), c.number(), a.field(), a.value(), c.fields(), c.assignees(), c.subIssues(), c.blockedBy(),
                    c.events(), c.pr()));
            case "add_sub_issue" -> put(new Card(c.key(), c.number(), c.title(), c.body(), c.fields(), c.assignees(),
                    plus(c.subIssues(), cards.get(a.other()).number()), c.blockedBy(), c.events(), c.pr()));
            case "add_blocked_by" -> put(new Card(c.key(), c.number(), c.title(), c.body(), c.fields(), c.assignees(), c.subIssues(),
                    plus(c.blockedBy(), cards.get(a.other()).number()), c.events(), c.pr()));
            case "set_field" -> put(withField(c, a.field(), a.value().isEmpty() ? null : a.value()));
            case "assign" -> {
                List<String> assignees = new ArrayList<>(c.assignees());
                assignees.add(a.value());
                put(new Card(c.key(), c.number(), c.title(), c.body(), c.fields(), assignees, c.subIssues(), c.blockedBy(), c.events(), c.pr()));
            }
            case "comment" -> put(withEvent(c, new Event(now, "comment", "github-actions[bot]", true, a.value())));
            default -> throw new IllegalArgumentException(a.kind());
        }
    }

    private void put(Card card) {
        cards.put(card.key(), card);
    }

    static Card withField(Card c, String field, String value) {
        return new Card(c.key(), c.number(), c.title(), c.body(), BoardPlan.with(c.fields(), field, value), c.assignees(), c.subIssues(),
                c.blockedBy(), c.events(), c.pr());
    }

    static Card withEvent(Card c, Event e) {
        List<Event> events = new ArrayList<>(c.events());
        events.add(e);
        return new Card(c.key(), c.number(), c.title(), c.body(), c.fields(), c.assignees(), c.subIssues(), c.blockedBy(), events, c.pr());
    }

    private static Set<Integer> plus(Set<Integer> set, int n) {
        Set<Integer> copy = new LinkedHashSet<>(set);
        copy.add(n);
        return copy;
    }
}
