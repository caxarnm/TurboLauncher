#!/bin/bash
# Компилирует логику лаунчера и запускает её тесты
. "$(dirname "$0")/env.sh"
JU=$(gl 'junit-4*.jar'):$(gl 'hamcrest-core*.jar'); rm -rf "$O"/{api,core,lc,h}
kc -jvm-target 17 -cp "$KLIB:$JU" -d "$O/api" $(find modrinth-api/src -name '*.kt')
kc -jvm-target 17 -cp "$KLIB:$JU" -d "$O/core" $(find core-runtime/src tools/androidstub -name '*.kt')
kc -jvm-target 17 -cp "$O/api:$O/core:$KLIB:$JU" -d "$O/lc" $(find launcher-core/src -name '*.kt')
java -cp "$O/lc:$O/api:$O/core:$KLIB:$JU" org.junit.runner.JUnitCore $(cd "$O" && find api core lc -name '*Test.class' | sed 's#^[a-z]*/##; s#\.class$##; s#/#.#g')
