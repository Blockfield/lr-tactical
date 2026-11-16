# LR Tactical — патч для Fabric 1.21.1

Patch and build recipe for LR Tactical on Fabric 1.21.1, used by the Blockfield client and server. Extracted from `netherg-io/blockfield-modpack` at `19cdb35`. Run `just setup`, `just check` and `just build` with native JDK 21, Python 3.12+, Node.js 22 and Just 1.57.0. JARs are stored in Releases, not Git. Upstream rights remain unchanged.

Upstream: https://cdn.modrinth.com/data/8hZjfq1y/versions/cTxYuDdW/lrtactical-1.21.1-0.4.1.jar

`just build` writes `files/mods/lrtactical-1.21.1-0.4.1-bf7.jar`. `BUILD-SHA256SUMS` records the verified candidate bytes; historical `SHA256SUMS` still describes the published bf1 artifact from `import-2.53.0` and is not replaced. The new M67 tuning (fuse 3.0 s, faster release, 8-block radius) needs no code changes downstream; publish bf7 as a new artifact and update both pack pins.

## Описание релиза

Файл `release-notes/<тег>.md` хранится в этом репозитории. Его содержимое используется
как тело GitHub Release и как вложение `release-notes.md`.
[Формат и подготовка](https://github.com/Blockfield/blockfield-client/blob/main/docs/RELEASE-NOTES.md)
описаны в клиентском репозитории; используйте его `scripts/release-notes-tool.py`
из проверенного клона для команд `skeleton` и `check` с параметрами
`--repository Blockfield/lr-tactical`, `--version <тег>` и `--kind mod`.
Укажите `backfilled: false`, а в `previous_version` — последнюю опубликованную
версию этой линии.

Публикуйте новый артефакт с контрольными суммами и описанием; старые релизы
не перезаписывайте. После выпуска обновите соответствующие пины сборки.

## Developer checks

Install Python 3.12+, Node.js 22 and Just 1.57.0, native JDK 21 (`JAVA_HOME`) on Linux or Windows. Quality tools stay in the project cache.

```sh
just setup
just check
just format
```

`just test` compiles checksum-pinned ASM fixtures with JDK 21 and executes the transformed fuse for negative, zero and positive lifetimes. It also checks client-only packet annotations, preserved LR camera/offhand callbacks, removal of the duplicate hand renderer, pass-through of mouse releases, the M67 index tuning and rejected upstream drift. Compiler checks use `--release 21 -Xlint:all -Werror`; Java processes are limited to 128 MB. Builds replace the candidate only after a successful transformation; imports never download or compile tools.

`just --list` lists supported build and application commands.

Условия использования: [LICENSE](LICENSE).
