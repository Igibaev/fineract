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

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Разобранные исходники монолита: все файлы из каталогов {@code <модуль>/src/main/java}, указатель типов по полному
 * имени и вычисление строковых констант. Разбор синтаксический, имена типов разрешаются по импортам и пакету.
 */
public final class SourceIndex {

    /** Один исходный файл: модуль, путь от корня репозитория и дерево разбора. */
    public record Source(String module, String path, String pkg, CompilationUnit cu) {

        /** Полное имя главного типа файла; вложенные типы относятся к нему. */
        public Optional<String> primaryType() {
            return cu.getTypes().stream().findFirst().map(t -> qualify(pkg, t.getNameAsString()));
        }
    }

    private static final int MAX_CONSTANT_DEPTH = 8;
    private static final String MAIN_JAVA = "src/main/java";
    private static final String SYSTEM_DIR = "monolith-cutter";

    private final Path root;
    private final List<Source> sources = new ArrayList<>();
    private final Map<String, Source> typeToSource = new TreeMap<>();
    private final Map<String, Expression> constants = new HashMap<>();
    private final Map<String, Source> constantSource = new HashMap<>();
    private final List<String> problems = new ArrayList<>();

    private SourceIndex(Path root) {
        this.root = root;
    }

    public static SourceIndex scan(Path root) throws IOException {
        return scan(root, List.of());
    }

    /** Разбирает исходники всех модулей, кроме исключённых (путь модуля от корня, например {@code fineract-e2e-tests}). */
    public static SourceIndex scan(Path root, List<String> excludeModules) throws IOException {
        SourceIndex index = new SourceIndex(root);
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_25));
        for (Path sourceRoot : sourceRoots(root)) {
            String rel = index.relative(sourceRoot);
            String module = rel.substring(0, rel.length() - MAIN_JAVA.length() - 1);
            if (excludeModules.contains(module)) {
                continue;
            }
            List<Path> files;
            try (Stream<Path> walk = Files.walk(sourceRoot)) {
                files = walk.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            }
            for (Path file : files) {
                index.parse(parser, module, file);
            }
        }
        return index;
    }

    /**
     * Все каталоги {@code <модуль>/src/main/java} под корнем, в том числе вложенные модули ({@code custom/acme/loan/job}).
     * Пропускаются каталоги {@code build}, скрытые каталоги и сама система ({@code monolith-cutter} в корне).
     */
    static List<Path> sourceRoots(Path root) throws IOException {
        List<Path> roots = new ArrayList<>();
        Path rootMain = root.resolve(MAIN_JAVA);
        Files.walkFileTree(root, new SimpleFileVisitor<>() {

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(root) && skipped(root, dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (dir.endsWith(MAIN_JAVA) && !dir.equals(rootMain)) {
                    roots.add(dir);
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        roots.sort(null);
        return roots;
    }

    /** Каталоги, которые не относятся к исходникам монолита. */
    static boolean skipped(Path root, Path dir) {
        String name = dir.getFileName().toString();
        return name.equals("build") || name.equals("node_modules") || name.startsWith(".") || dir.equals(root.resolve(SYSTEM_DIR));
    }

    private void parse(JavaParser parser, String module, Path file) throws IOException {
        String path = relative(file);
        ParseResult<CompilationUnit> result = parser.parse(file);
        Optional<CompilationUnit> parsed = result.getResult();
        if (!result.isSuccessful() || parsed.isEmpty()) {
            problems.add("unparsed: " + path);
            return;
        }
        CompilationUnit cu = parsed.get();
        String pkg = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
        Source source = new Source(module, path, pkg, cu);
        sources.add(source);
        for (TypeDeclaration<?> type : cu.getTypes()) {
            String fqn = qualify(pkg, type.getNameAsString());
            Source previous = typeToSource.putIfAbsent(fqn, source);
            if (previous != null) {
                problems.add("duplicate type: " + fqn + " in " + previous.path() + " and " + path);
            }
            indexConstants(fqn, type, source);
        }
    }

    private void indexConstants(String ownerFqn, TypeDeclaration<?> type, Source source) {
        for (FieldDeclaration field : type.getFields()) {
            boolean constant = (field.isStatic() && field.isFinal()) || isInterface(type);
            if (!constant) {
                continue;
            }
            for (VariableDeclarator variable : field.getVariables()) {
                variable.getInitializer().ifPresent(init -> {
                    String key = ownerFqn + "#" + variable.getNameAsString();
                    constants.putIfAbsent(key, init);
                    constantSource.putIfAbsent(key, source);
                });
            }
        }
        for (var member : type.getMembers()) {
            if (member instanceof TypeDeclaration<?> nested) {
                indexConstants(ownerFqn + "." + nested.getNameAsString(), nested, source);
            }
        }
    }

    private static boolean isInterface(TypeDeclaration<?> type) {
        return type.isClassOrInterfaceDeclaration() && type.asClassOrInterfaceDeclaration().isInterface();
    }

    public List<Source> sources() {
        return List.copyOf(sources);
    }

    public List<String> problems() {
        return List.copyOf(problems);
    }

    public Path root() {
        return root;
    }

    public String relative(Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    public Optional<Source> sourceOfType(String fqn) {
        return Optional.ofNullable(typeToSource.get(fqn));
    }

    /**
     * Разрешает простое имя типа, встреченное в файле, в полное имя типа монолита. Порядок как в языке: точный импорт,
     * тот же пакет, импорт со звёздочкой. Имена вне монолита (JDK, библиотеки) не разрешаются.
     */
    public Optional<String> resolveType(Source source, String simpleName) {
        for (ImportDeclaration imp : source.cu().getImports()) {
            if (!imp.isStatic() && !imp.isAsterisk() && imp.getName().getIdentifier().equals(simpleName)) {
                String fqn = imp.getNameAsString();
                return typeToSource.containsKey(fqn) ? Optional.of(fqn) : Optional.empty();
            }
        }
        String samePackage = qualify(source.pkg(), simpleName);
        if (typeToSource.containsKey(samePackage)) {
            return Optional.of(samePackage);
        }
        for (ImportDeclaration imp : source.cu().getImports()) {
            if (!imp.isStatic() && imp.isAsterisk()) {
                String fqn = imp.getNameAsString() + "." + simpleName;
                if (typeToSource.containsKey(fqn)) {
                    return Optional.of(fqn);
                }
            }
        }
        return Optional.empty();
    }

    /** Вычисляет строковое выражение: литералы, конкатенацию и ссылки на строковые константы монолита. */
    public Optional<String> evaluate(Source source, Expression expression) {
        return evaluate(source, expression, 0);
    }

    private Optional<String> evaluate(Source source, Expression expression, int depth) {
        if (depth > MAX_CONSTANT_DEPTH) {
            return Optional.empty();
        }
        if (expression instanceof TextBlockLiteralExpr block) {
            return Optional.of(block.asString());
        }
        if (expression instanceof StringLiteralExpr literal) {
            return Optional.of(literal.asString());
        }
        if (expression instanceof EnclosedExpr enclosed) {
            return evaluate(source, enclosed.getInner(), depth + 1);
        }
        if (expression instanceof BinaryExpr binary && binary.getOperator() == BinaryExpr.Operator.PLUS) {
            Optional<String> left = evaluate(source, binary.getLeft(), depth + 1);
            Optional<String> right = evaluate(source, binary.getRight(), depth + 1);
            return left.isPresent() && right.isPresent() ? Optional.of(left.get() + right.get()) : Optional.empty();
        }
        if (expression instanceof NameExpr name) {
            return constantKey(source, name.getNameAsString()).flatMap(key -> evaluateConstant(key, depth));
        }
        if (expression instanceof FieldAccessExpr access && access.getScope() instanceof NameExpr scope) {
            Optional<String> owner = resolveType(source, scope.getNameAsString());
            if (owner.isEmpty()) {
                owner = nestedType(source, scope.getNameAsString());
            }
            return owner.map(o -> o + "#" + access.getNameAsString()).flatMap(key -> evaluateConstant(key, depth));
        }
        return Optional.empty();
    }

    private Optional<String> evaluateConstant(String key, int depth) {
        Expression init = constants.get(key);
        return init == null ? Optional.empty() : evaluate(constantSource.get(key), init, depth + 1);
    }

    private Optional<String> nestedType(Source source, String simpleName) {
        return source.primaryType().map(p -> p + "." + simpleName).filter(fqn -> constants.keySet().stream().anyMatch(k -> k.startsWith(fqn + "#")));
    }

    private Optional<String> constantKey(Source source, String name) {
        for (TypeDeclaration<?> type : source.cu().getTypes()) {
            String key = qualify(source.pkg(), type.getNameAsString()) + "#" + name;
            if (constants.containsKey(key)) {
                return Optional.of(key);
            }
        }
        for (ImportDeclaration imp : source.cu().getImports()) {
            if (!imp.isStatic()) {
                continue;
            }
            String key = imp.isAsterisk() ? imp.getNameAsString() + "#" + name
                    : imp.getName().getIdentifier().equals(name) ? imp.getName().getQualifier().map(q -> q.asString() + "#" + name).orElse(null)
                            : null;
            if (key != null && constants.containsKey(key)) {
                return Optional.of(key);
            }
        }
        return Optional.empty();
    }

    static String qualify(String pkg, String simpleName) {
        return pkg.isEmpty() ? simpleName : pkg + "." + simpleName;
    }
}
