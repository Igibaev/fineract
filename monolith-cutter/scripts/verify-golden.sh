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

# Проверка эталона: каждая строка-доказательство должна существовать в исходниках.
# Usage: verify-golden.sh <golden.json> [repo-root]
# Код выхода: 0 - PASS, 1 - FAIL (факт не подтверждён), 2 - INVALID (ошибка запуска).
# Сдвиг номера строки при найденном тексте - предупреждение, а не провал.

set -euo pipefail

if [[ $# -lt 1 || ! -f "$1" ]]; then
    echo "INVALID: usage: verify-golden.sh <golden.json> [repo-root]" >&2
    exit 2
fi
golden="$1"
root="${2:-.}"

total=0
bad=0
drift=0
while IFS=$'\t' read -r id path line match; do
    total=$((total + 1))
    file="$root/$path"
    if [[ ! -f "$file" ]]; then
        echo "FAIL  $id: no file $path"
        bad=$((bad + 1))
        continue
    fi
    hits="$(grep -nF -- "$match" "$file" | cut -d: -f1 || true)"
    count="$(printf '%s' "$hits" | grep -c . || true)"
    if [[ "$count" -ne 1 ]]; then
        echo "FAIL  $id: expected exactly 1 match in $path, found $count"
        bad=$((bad + 1))
    elif [[ "$hits" != "$line" ]]; then
        echo "DRIFT $id: $path line $line -> $hits"
        drift=$((drift + 1))
    fi
done < <(jq -r '.facts[] | [.id, .evidence.path, (.evidence.line | tostring), .evidence.match] | @tsv' "$golden")

if [[ $total -eq 0 ]]; then
    echo "INVALID: no facts in $golden" >&2
    exit 2
fi
echo "facts: $total, failed: $bad, line drift: $drift"
[[ $bad -eq 0 ]] && echo "PASS" || { echo "FAIL"; exit 1; }
