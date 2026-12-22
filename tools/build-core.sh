#!/bin/bash
# Пересобирает app-overlay/libs/turbo-core.jar. Запускать после любой правки launcher-core, modrinth-api, core-runtime
. "$(dirname "$0")/env.sh"
A=$C/sdk/android-34/android.jar
if [ ! -f "$A" ]; then rm -rf "$C/sdk"; git clone -q --filter=blob:none --no-checkout https://github.com/Sable/android-platforms "$C/sdk"
  git -C "$C/sdk" sparse-checkout set android-34; git -C "$C/sdk" checkout -q $SDK_COMMIT; fi
rm -rf "$O/rel"
kc -jvm-target 1.8 -no-jdk -language-version 2.2 -api-version 2.2 -cp "$A:$KLIB" -d "$O/rel" $(find */src/main/kotlin -name '*.kt')
mkdir -p app-overlay/libs; jar cf app-overlay/libs/turbo-core.jar -C "$O/rel" .; ls -l app-overlay/libs/turbo-core.jar
