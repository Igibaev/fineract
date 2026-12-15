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

import java.util.List;
import org.apache.fineract.cutter.MapBuilder.GradleDependency;
import org.junit.jupiter.api.Test;

class GradleDependenciesTest {

    @Test
    void recognisesPlainNamedNestedAndMultilineProjectDependencies() {
        String text = """
                dependencies {
                    implementation(project(path: ':fineract-core'))
                    api project(':custom:acme:loan:job')
                    implementation(
                            project(path: ':fineract-avro-schemas')
                            )
                    testImplementation testFixtures(project(':fineract-querydsl'))
                    implementation('org.apache.avro:avro')
                }
                """;
        assertEquals(List.of(new GradleDependency("fineract-core", 2, "implementation"),
                new GradleDependency("custom/acme/loan/job", 3, "api"),
                new GradleDependency("fineract-avro-schemas", 5, "implementation"),
                new GradleDependency("fineract-querydsl", 7, "testFixtures")), MapBuilder.gradleDependencies(text));
    }

    @Test
    void joinsRestPaths() {
        assertEquals("/v1/loans", MapBuilder.joinPath("/v1/loans", ""));
        assertEquals("/v1/loans/{id}", MapBuilder.joinPath("v1/loans", "{id}"));
        assertEquals("/v1/loans/{id}", MapBuilder.joinPath("/v1/loans/", "/{id}"));
    }
}
