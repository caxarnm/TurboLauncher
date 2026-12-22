# Общие пути и скачивание инструментов. Подключается остальными скриптами: . tools/env.sh
set -euo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd); C=$ROOT/.tools; O=$C/out; mkdir -p "$C" "$O"
unset _JAVA_OPTIONS || true; export LC_ALL=C.UTF-8 JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8'
YARN_COMMIT=33ac4315404792c41a162869b19161f475b89bfb; SDK_COMMIT=1e98db1a199e8f7f85541af26bfc27019501b132
# Компилятор Kotlin берём из пакета pip: Maven и сайты Google в облачной среде Claude закрыты.
if [ ! -f "$C/ser.jar" ]; then
  python3 -m pip download -q --no-deps -d "$C" kotlin-jupyter-kernel==0.19.0.944
  mkdir -p "$C/x" "$C/s/keep/META-INF/services" "$C/c"; unzip -qo "$C"/kotlin_jupyter_kernel*.whl -d "$C/x"
  F=$(ls "$C"/x/run_kotlin_kernel/jars/kotlin-jupyter-kernel*-all.jar)
  (cd "$C/c" && unzip -qo "$F" 'kotlinx/coroutines/*' 'META-INF/kotlinx-coroutines*' && jar cf "$C/co.jar" .)
  cd "$C/s"; unzip -qo "$F" 'org/jetbrains/kotlinx/serialization/compiler/*'; cp -r org keep/
  echo org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar > keep/META-INF/services/org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
  echo org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationPluginOptions > keep/META-INF/services/org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
  jar cf "$C/ser.jar" -C keep .
fi
J=$C/x/run_kotlin_kernel/jars; FAT=$(ls "$J"/kotlin-jupyter-kernel*-all.jar)
KLIB=$J/kotlinx-serialization-core-jvm-1.9.0.jar:$J/kotlinx-serialization-json-jvm-1.9.0.jar:$C/co.jar:$(ls "$J"/kotlin-stdlib-2*.jar)
kc() { java -Xmx3g -cp "$FAT" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -Xplugin="$C/ser.jar" "$@"; }
# JUnit и ASM лежат внутри любой установки Gradle 8
gl() { local f; f=$(find -L "${GRADLE_HOME:-/opt/gradle}/lib" -name "$1" 2>/dev/null | head -1); [ -n "$f" ] || { echo "Нет $1: укажите GRADLE_HOME" >&2; exit 1; }; echo "$f"; }
cd "$ROOT"
