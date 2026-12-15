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

# Проверка write-периметра системы распила.
# Вход: список изменённых путей на stdin, по одному в строке.
# Usage: check-scope.sh <allowlist-file> < changed-paths
# Код выхода: 0 - PASS, 1 - FAIL (нарушение периметра), 2 - INVALID (ошибка запуска).
#
# Формат allowlist: строки "allow <glob>" и "protected <glob>".
#   allow     - путь разрешено менять в PR системы;
#   protected - проверки и эталоны: их нельзя менять в одном PR с остальным кодом.
# В glob "**" и "*" совпадают с любой последовательностью символов, включая "/".

set -euo pipefail

if [[ $# -ne 1 || ! -f "$1" ]]; then
    echo "INVALID: usage: check-scope.sh <allowlist-file> < changed-paths" >&2
    exit 2
fi

allow=()
protected=()
while read -r kind glob; do
    case "$kind" in
        allow) allow+=("$glob") ;;
        protected) protected+=("$glob") ;;
        '' | '#'*) ;;
        *)
            echo "INVALID: unknown rule kind '$kind' in $1" >&2
            exit 2
            ;;
    esac
done < "$1"

matches_any() {
    local path="$1"
    shift
    local glob
    for glob in "$@"; do
        # shellcheck disable=SC2053
        if [[ "$path" == ${glob//\*\*/\*} ]]; then
            return 0
        fi
    done
    return 1
}

outside=()
prot=()
plain=()
total=0
while IFS= read -r path; do
    [[ -z "$path" ]] && continue
    total=$((total + 1))
    if ! matches_any "$path" "${allow[@]}"; then
        outside+=("$path")
    elif matches_any "$path" "${protected[@]}"; then
        prot+=("$path")
    else
        plain+=("$path")
    fi
done

status=0
if [[ ${#outside[@]} -gt 0 ]]; then
    echo "FAIL: ${#outside[@]} path(s) outside the write scope:"
    printf '  %s\n' "${outside[@]}"
    status=1
fi
if [[ ${#prot[@]} -gt 0 && ${#plain[@]} -gt 0 ]]; then
    echo "FAIL: protected checks are changed together with other code; split the PR:"
    printf '  protected: %s\n' "${prot[@]}"
    printf '  other:     %s\n' "${plain[@]}"
    status=1
fi
if [[ $status -eq 0 ]]; then
    echo "PASS: $total path(s) inside the write scope"
fi
exit $status
