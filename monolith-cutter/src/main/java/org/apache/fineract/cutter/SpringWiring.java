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

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.apache.fineract.cutter.CodeMap.Origin;
import org.apache.fineract.cutter.SourceIndex.Source;

/**
 * Связи Spring в карте всего монолита (срез 3f), по синтаксису, без LLM.
 *
 * <ul>
 * <li>{@code injects}: поле или параметр конструктора типа интерфейса монолита → бин, который его реализует. Бин — класс
 * со стереотипом ({@code @Service}, {@code @Component}, ...) или класс, созданный через {@code new} в методе {@code @Bean}.
 * Одна реализация — {@code code}; несколько — {@code suspected} к каждой, если {@code @Qualifier} не выбрал одну по имени
 * бина.</li>
 * <li>{@code accesses_table} с {@code access: write}: вызов {@code save}, {@code delete} и подобных на поле-репозитории
 * Spring Data — связь от вызывающего класса к таблице сущности репозитория.</li>
 * </ul>
 */
final class SpringWiring {

    private static final Set<String> STEREOTYPES = Set.of("Component", "Service", "Repository", "Controller", "RestController",
            "Configuration");
    private static final Set<String> WRITE_METHODS = Set.of("save", "saveAndFlush", "saveAll", "saveAllAndFlush", "delete", "deleteAll",
            "deleteById", "deleteAllById", "deleteInBatch", "deleteAllInBatch", "deleteAllByIdInBatch");

    private final SourceIndex index;
    private final CodeMap map;
    private final Map<String, ClassOrInterfaceDeclaration> types = new HashMap<>();
    private final Map<String, Source> sourceOf = new HashMap<>();
    private final Map<String, String> beanName = new TreeMap<>();
    private final Map<String, Set<String>> implementations = new TreeMap<>();

    SpringWiring(SourceIndex index, CodeMap map) {
        this.index = index;
        this.map = map;
    }

    void run() {
        for (Source source : index.sources()) {
            source.primaryType().ifPresent(fqn -> source.cu().getPrimaryType().filter(t -> t.isClassOrInterfaceDeclaration()).ifPresent(t -> {
                types.put(fqn, t.asClassOrInterfaceDeclaration());
                sourceOf.put(fqn, source);
            }));
        }
        beans();
        for (String bean : beanName.keySet()) {
            for (String iface : supertypes(bean, new TreeSet<>())) {
                implementations.computeIfAbsent(iface, k -> new TreeSet<>()).add(bean);
            }
        }
        Map<String, String> repositoryTable = new HashMap<>();
        map.edges().stream().filter(e -> e.kind().equals("accesses_table") && "spring-data-repository".equals(e.attrs().get("via")))
                .forEach(e -> repositoryTable.put(e.from().substring("class:".length()), e.to()));
        for (Map.Entry<String, ClassOrInterfaceDeclaration> type : new TreeMap<>(types).entrySet()) {
            if (!type.getValue().isInterface()) {
                injections(type.getKey(), type.getValue());
                repositoryWrites(type.getKey(), type.getValue(), repositoryTable);
            }
        }
        map.notBuilt("spring_injection_limits", "Внедрение списком или картой бинов, @Primary, профили и условные бины не разбираются; "
                + "запись через репозиторий видна, только если он поле класса.");
    }

    // --- бины ------------------------------------------------------------------------------------------------

    private void beans() {
        for (Map.Entry<String, ClassOrInterfaceDeclaration> type : types.entrySet()) {
            ClassOrInterfaceDeclaration decl = type.getValue();
            if (!decl.isInterface() && !decl.isAbstract()) {
                decl.getAnnotations().stream().filter(a -> STEREOTYPES.contains(a.getNameAsString())).findFirst()
                        .ifPresent(a -> beanName.put(type.getKey(), literal(a).orElse(decapitalize(decl.getNameAsString()))));
            }
            Source source = sourceOf.get(type.getKey());
            for (MethodDeclaration method : decl.getMethods()) {
                Optional<AnnotationExpr> bean = method.getAnnotationByName("Bean");
                if (bean.isEmpty()) {
                    continue;
                }
                for (ObjectCreationExpr created : method.findAll(ObjectCreationExpr.class)) {
                    index.resolveType(source, created.getType().getNameAsString()).filter(types::containsKey)
                            .ifPresent(fqn -> beanName.putIfAbsent(fqn, literal(bean.get()).orElse(method.getNameAsString())));
                }
            }
        }
    }

    /** Все интерфейсы монолита, которые тип реализует напрямую, через родителя или через расширение интерфейса. */
    private Set<String> supertypes(String fqn, Set<String> seen) {
        ClassOrInterfaceDeclaration decl = types.get(fqn);
        if (decl == null) {
            return seen;
        }
        List<ClassOrInterfaceType> parents = new ArrayList<>(decl.getImplementedTypes());
        parents.addAll(decl.getExtendedTypes());
        for (ClassOrInterfaceType parent : parents) {
            index.resolveType(sourceOf.get(fqn), parent.getNameAsString()).filter(types::containsKey).ifPresent(p -> {
                if (types.get(p).isInterface() && seen.add(p) || !types.get(p).isInterface()) {
                    supertypes(p, seen);
                }
            });
        }
        return seen;
    }

    // --- внедрение -------------------------------------------------------------------------------------------

    private void injections(String fqn, ClassOrInterfaceDeclaration decl) {
        Source source = sourceOf.get(fqn);
        for (FieldDeclaration field : decl.getFields()) {
            if (!field.isStatic()) {
                field.getVariables().forEach(v -> inject(fqn, source, v.getType(), field.getAnnotations(), "field", v));
            }
        }
        for (ConstructorDeclaration constructor : decl.getConstructors()) {
            for (Parameter p : constructor.getParameters()) {
                inject(fqn, source, p.getType(), p.getAnnotations(), "constructor", p);
            }
        }
    }

    private void inject(String from, Source source, Type type, NodeList<AnnotationExpr> annotations, String via, Node at) {
        if (!type.isClassOrInterfaceType()) {
            return;
        }
        Optional<String> iface = index.resolveType(source, type.asClassOrInterfaceType().getNameAsString())
                .filter(t -> types.containsKey(t) && types.get(t).isInterface());
        if (iface.isEmpty()) {
            return;
        }
        Set<String> candidates = new TreeSet<>(implementations.getOrDefault(iface.get(), Set.of()));
        candidates.remove(from);
        Optional<String> qualifier = annotations.stream().filter(a -> a.getNameAsString().equals("Qualifier")).findFirst()
                .flatMap(SpringWiring::literal);
        if (qualifier.isPresent()) {
            candidates.removeIf(c -> !qualifier.get().equals(beanName.get(c)));
        }
        Origin origin = candidates.size() == 1 ? Origin.CODE : Origin.SUSPECTED;
        for (String to : candidates) {
            map.edge("class:" + from, "class:" + to, "injects", origin, source.path(), line(at),
                    Map.of("via", via, "interface", iface.get(), "candidates", String.valueOf(candidates.size())));
        }
    }

    // --- запись через репозиторий ----------------------------------------------------------------------------

    private void repositoryWrites(String fqn, ClassOrInterfaceDeclaration decl, Map<String, String> repositoryTable) {
        Source source = sourceOf.get(fqn);
        Map<String, String> repositoryField = new HashMap<>();
        for (FieldDeclaration field : decl.getFields()) {
            field.getVariables().forEach(v -> {
                if (v.getType().isClassOrInterfaceType()) {
                    index.resolveType(source, v.getType().asClassOrInterfaceType().getNameAsString()).filter(repositoryTable::containsKey)
                            .ifPresent(r -> repositoryField.put(v.getNameAsString(), r));
                }
            });
        }
        for (MethodCallExpr call : decl.findAll(MethodCallExpr.class)) {
            if (!WRITE_METHODS.contains(call.getNameAsString()) || call.getScope().isEmpty()) {
                continue;
            }
            Expression scope = call.getScope().get();
            String name = scope instanceof NameExpr n ? n.getNameAsString()
                    : scope instanceof FieldAccessExpr f && f.getScope().isThisExpr() ? f.getNameAsString() : null;
            String repository = name == null ? null : repositoryField.get(name);
            if (repository != null && !repository.equals(fqn)) {
                map.edge("class:" + fqn, repositoryTable.get(repository), "accesses_table", Origin.CODE, source.path(), line(call),
                        Map.of("via", "repository-call", "access", "write", "repository", repository));
            }
        }
    }

    // --- общее -----------------------------------------------------------------------------------------------

    private static Optional<String> literal(AnnotationExpr annotation) {
        Expression value = null;
        if (annotation instanceof SingleMemberAnnotationExpr single) {
            value = single.getMemberValue();
        } else if (annotation instanceof NormalAnnotationExpr normal) {
            value = normal.getPairs().stream().filter(p -> p.getNameAsString().equals("value") || p.getNameAsString().equals("name"))
                    .map(p -> p.getValue()).findFirst().orElse(null);
        }
        return value instanceof StringLiteralExpr s ? Optional.of(s.getValue()) : Optional.empty();
    }

    private static String decapitalize(String name) {
        return name.isEmpty() ? name : Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private static int line(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }
}
