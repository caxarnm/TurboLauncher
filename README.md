# TurboLauncher 0.1.0

Лаунчер Minecraft: Java Edition для Android 8 и новее, настроенный под Snapdragon 685.
Игру запускает движок [Amethyst](https://github.com/AngelAuraMC/Amethyst-Android) (LGPL-3.0).
Не является официальным продуктом Minecraft и не связан с Mojang и Microsoft.

## Как получить APK

Сборка идёт на серверах GitHub: файл `.github/workflows/build.yml` скачивает движок,
накладывает на него TurboLauncher и собирает APK. Готовый файл появляется в разделе **Releases**.

## Что где лежит

- `web/` — экран лаунчера: утверждённый макет `page.html`, подключение `native.js` и сборщик `build.py`
- `launcher-core/` — сборки, моды, копии, разбор ошибок
- `modrinth-api/` — магазин и докачка
- `core-runtime/` — память, флаги Java и графика под телефон
- `pocket-ui-mod/` — мод Pocket UI
- `app-overlay/` — всё, что добавляется в движок: Android-код, картинки, `turbo-core.jar`
- `scripts/apply.py` — накладывает `app-overlay` на движок
- `tools/` — сборка и проверки без телефона
- `CLAUDE.md` — память проекта для Claude Code

`turbo-core.jar` собран из папок `launcher-core`, `modrinth-api` и `core-runtime` этого проекта.

## Лицензии

Движок — LGPL-3.0: раздавая APK, дайте ссылку на этот проект и на исходники движка.
Шрифт Golos Text — OFL. Значки Lucide — ISC. Фотографии — Unsplash и Pexels.
