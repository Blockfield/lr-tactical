---
schema_version: 1
repository: Blockfield/lr-tactical
version: bf8
previous_version: bf7
date: 2026-12-11
kind: mod
backfilled: false
---

# Blockfield/lr-tactical bf8

## Кратко

LR Tactical bf8 убирает обходной ASM-патч сущностей (`EntityType.Builder.build(String)`
-> `build()` без id для 6 типов гранат/облаков): пропуском ванильного
DataFixer-поиска для модовых id теперь занимается общий миксин Blockfield
(`EntityTypeBuilderMixin`, `blockfield#646`), поэтому классы сущностей в
кандидате идентичны апстриму. Апстрим тот же (LR Tactical 0.4.1), тюнинг M67
из bf7 сохранён.

## Для игроков

Ничего не меняется: гранаты и облака регистрируются реестром с теми же id,
строки `ERROR "No data fixer registered"` в логе сервера пропадают за счёт
общего миксина пака. M67 из bf7 (запал 3.0 с, быстрый выход из руки, радиус
8 блоков) без изменений.

## Технические изменения

- `scripts/PatchLrTactical.java`, `tests/LrPatchChecks.java`: удалён шаг
  `fixEntityDataFixers` и его фикстуры — 6 классов сущностей (Grenade, Sticky,
  Smoke, Stun, EffectCloud, sp.SpEffectCloud) больше не трансформируются.
- Сборка пишет `files/mods/lrtactical-1.21.1-0.4.1-bf8.jar`, каноническая
  контрольная сумма записана в `BUILD-SHA256SUMS`.

## Обновлённые компоненты

Upstream остаётся LR Tactical 0.4.1 для Fabric 1.21.1. По сравнению с bf7 из
сборки исключён только ASM-шаг сущностей; M67-тюнинг, SBM hand ownership,
молибден-анимации и пропуск release в `LrInputRouter` совпадают с bf7.

## Совместимость и необходимые действия

Мод имеет `side = "both"`: после публикации новый URL и SHA-512 должны быть закреплены на клиенте и сервере одновременно; обновление пина — отдельным PR в `Blockfield/blockfield`.

## Известные проблемы

Нет.

## Источники и ограничения полноты

- Проверено `just check` и `just build` (детерминированная сборка).
