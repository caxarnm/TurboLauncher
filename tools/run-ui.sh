#!/bin/bash
# Экран лаунчера в браузере на http://127.0.0.1:8799 с настоящей логикой и поддельным каталогом модов. Аргумент: папка для данных
. "$(dirname "$0")/env.sh"
[ -d "$O/lc" ] || bash tools/test-core.sh >&2
D=${1:-$O/hroot}; rm -rf "$D"; mkdir -p "$D"
[ -d "$O/h" ] || kc -jvm-target 17 -cp "$KLIB:$O/lc:$O/api:$O/core" -d "$O/h" tools/harness/Main.kt >&2
exec java -cp "$O/h:$O/lc:$O/api:$O/core:$KLIB" MainKt "$D" app-overlay/assets/turbo
