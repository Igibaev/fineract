# Проверка ступени перед сдачей

Вход: ветка с изменениями, базовая ветка (`origin/develop`), номер ступени N.

1. Зафиксировать SHA: `git rev-parse HEAD`.
2. Периметр: `git diff --name-only origin/develop...HEAD | bash monolith-cutter/scripts/check-scope.sh monolith-cutter/scope/write-allowlist.txt`.
3. Чувствительность проверки периметра: `bash monolith-cutter/scripts/test-check-scope.sh`.
4. Эталон: `bash monolith-cutter/scripts/verify-golden.sh monolith-cutter/golden/loanaccount.json .`.
5. Остальные команды из `monolith-cutter/docs/DOD.md`, применимые к ступени.
6. Записать в `monolith-cutter/spec/stage-N/REPORT.md`: SHA, каждую команду, её статус из шести и что не проверено.

Результат: обновлённый REPORT.md, в котором каждая проверка имеет статус и SHA.

Стоп: любая проверка не PASS — не чинить проверку и не ослаблять её; записать
статус и причину, вернуться к TASKS. FAIL пункта 4 после обновления из апстрима
означает, что исходники ушли от эталона: это вопрос владельцу эталона, а не
повод править эталон самому.
