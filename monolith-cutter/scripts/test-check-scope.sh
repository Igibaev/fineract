#!/bin/bash

# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements. See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership. The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License. You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied. See the License for the
# specific language governing permissions and limitations
# under the License.

# Проверка чувствительности check-scope.sh на засеянных нарушениях.
# Usage: test-check-scope.sh
# Код выхода: 0 - все случаи дали ожидаемый результат, 1 - иначе.

set -uo pipefail

dir="$(cd "$(dirname "$0")" && pwd)"
allowlist="$dir/../scope/write-allowlist.txt"
failed=0

expect() {
    local name="$1" want="$2"
    shift 2
    printf '%s\n' "$@" | "$dir/check-scope.sh" "$allowlist" > /dev/null 2>&1
    local got=$?
    if [[ $got -eq $want ]]; then
        echo "ok    $name (exit $got)"
    else
        echo "WRONG $name: want exit $want, got $got"
        failed=1
    fi
}

expect "код системы внутри периметра" 0 \
    "monolith-cutter/src/main/java/A.java" "monolith-cutter/docs/DOD.md" "AGENTS.md"
expect "засеяно: файл монолита" 1 \
    "monolith-cutter/docs/DOD.md" "fineract-loan/src/main/java/org/apache/fineract/portfolio/loanaccount/domain/Loan.java"
expect "засеяно: сборка монолита" 1 "settings.gradle"
expect "засеяно: чужой workflow" 1 ".github/workflows/build-core.yml"
expect "засеяно: похожее имя каталога" 1 "monolith-cutter-evil/x.txt"
expect "только защищённые файлы" 0 \
    "monolith-cutter/golden/loanaccount.json" ".github/workflows/cutter-scope.yml"
expect "засеяно: эталон вместе с кодом" 1 \
    "monolith-cutter/golden/loanaccount.json" "monolith-cutter/src/main/java/A.java"
expect "засеяно: проверка вместе с кодом" 1 \
    "monolith-cutter/scripts/check-scope.sh" "monolith-cutter/docs/DOD.md"
expect "пустой список" 0 ""

"$dir/check-scope.sh" /nonexistent < /dev/null > /dev/null 2>&1
if [[ $? -eq 2 ]]; then
    echo "ok    нет allowlist даёт INVALID (exit 2)"
else
    echo "WRONG нет allowlist: want exit 2"
    failed=1
fi

exit $failed
