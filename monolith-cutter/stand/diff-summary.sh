#!/usr/bin/env bash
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

# Сводка diff.md replay-diff для лога: первые строки отчёта, затем число расхождений по
# (вид, таблица, столбец) и до трёх примеров на каждую пару. Полный отчёт — в артефакте.
set -uo pipefail
f="${1:?usage: diff-summary.sh diff.md}"
[ -f "$f" ] || { echo "diff.md not written"; exit 0; }
sed -n '1,4p' "$f"
echo
echo "| Вид | Таблица | Столбец | Строк |"
echo "|---|---|---|---|"
awk -F' \\| ' '/^\| [a-z]/ { gsub(/^\| /, "", $1); k=$1" | "$2" | "$4; n[k]++ } END { for (k in n) print "| " k " | " n[k] " |" }' "$f" | sort
echo
echo "Примеры (до 3 на пару таблица/столбец):"
awk -F' \\| ' '/^\| [a-z]/ { k=$2"|"$4; if (c[k]++ < 3) print }' "$f"
