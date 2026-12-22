#!/bin/bash
# Собирает мод Pocket UI без Loom: компиляция по заглушкам, проверка на симуляторе, перевод имён yarn -> intermediary
. "$(dirname "$0")/env.sh"
if [ ! -d "$C/yarn/mappings" ]; then rm -rf "$C/yarn"; git init -q "$C/yarn"; git -C "$C/yarn" fetch -q --depth 1 https://github.com/FabricMC/yarn $YARN_COMMIT; git -C "$C/yarn" checkout -q FETCH_HEAD; fi
ASM=$(gl 'asm-9*.jar'):$(gl 'asm-commons-9*.jar'):$(gl 'asm-tree-9*.jar'); S=pocket-ui-mod/src/main; M=$O/mod
rm -rf "$M"; mkdir -p "$M"/{stub,cls,tool,out}
javac -nowarn --release 21 -d "$M/stub" $(find tools/mod-stubs -name '*.java')
javac -nowarn --release 21 -cp "$M/stub" -d "$M/cls" $(find $S/java -name '*.java')
javac -nowarn -cp "$ASM:$M/stub:$M/cls" -d "$M/tool" tools/Sim.java tools/Remap.java
java -cp "$M/tool:$M/cls:$M/stub" Sim
java -cp "$ASM:$M/tool" Remap "$C/yarn/mappings" "$M/stub" "$M/cls" "$M/out"
cp $S/resources/* "$M/out/"; mkdir -p app-overlay/assets/turbo-mods; jar cf app-overlay/assets/turbo-mods/PocketUI.jar -C "$M/out" .; ls -l app-overlay/assets/turbo-mods/PocketUI.jar
