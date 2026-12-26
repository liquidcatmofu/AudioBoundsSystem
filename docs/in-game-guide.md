# In-game guide

## Decision

ABS publishes a data-driven GuideME guide with ID `abs:guide`. GuideME is optional. It is not bundled into ABS, is not a Core dependency and is not required to join or run an ABS server.

For Minecraft 1.20.1 the selected baseline is GuideME 20.1.5 on Forge. The upstream 1.20.1 artifact is Forge-only, while ABS also supports Fabric. Consequently:

- Forge development runs include GuideME 20.1.5 as `modRuntimeOnly` so the guide can be tested;
- Forge metadata declares GuideME as an optional dependency ordered after ABS;
- Fabric carries the inert guide resources but has no GuideME dependency;
- `/abs help` is the supported fallback on every loader. On Fabric it explicitly explains that GuideME has no Minecraft 1.20.1 Fabric build and links to the GitHub documentation;
- `/abs guide` remains registered on Fabric as an explanatory command rather than disappearing silently. It points to `/abs help`, GitHub and the Forge plus GuideME option;
- `/abs guide` never grants permissions or changes server state.

## Resources and access

The guide definition is `assets/abs/guideme_guides/guide.json`. Pages are Markdown under `assets/abs/guides/abs/guide/`. Japanese is the default language. Future translations use GuideME's `_<language-code>` subdirectories without changing page IDs.

When GuideME is loaded, `/abs guide` sends a clickable client command for `/guidemec abs:guide open`. GuideME 20.1.5 registers this argument order even though its published commands page shows `/guidemec open <guide-id>`. ABS follows the executable 20.1.5 command tree. The client-side command opens the guide for the invoking player and does not require the server-side OP-only command that can target other players. With GuideME absent, `/abs guide` explains the optional dependency and points to `/abs help`.

GuideME itself does not provide a screen that enumerates every installed guide. AE2 supplies its own guide entry point; it is not a generic GuideME catalog. ABS therefore opens `abs:guide` directly. A physical generic guide item can still be created by an operator with `/guideme give @s abs:guide`.

Forge development runs include GuideME by default. To exercise the no-GuideME fallback without editing Gradle files, launch with:

```text
./gradlew :forge:runClientNoGuideMe -Pguideme_dev_runtime=false
```

The dedicated task uses `forge/run-client-no-guideme`, avoiding removal of GuideME's generic guide item from a development world previously opened with GuideME. Use the normal `./gradlew :forge:runClient` to restore the GuideME-enabled development run. Do not open the same valuable test world alternately with and without GuideME.

## Content rules

The guide is a player-facing explanation, not the normative authorization specification. Security-sensitive statements must remain consistent with [organization-and-authorization.md](organization-and-authorization.md). Commands shown in the guide must remain subject to their normal server-side permission checks; GuideME command links do not bypass those checks.

Each stable ABS block or item should declare its guide page through `item_ids`, enabling GuideME's item-to-page navigation. Pages should explain the visible success/denial state and avoid implying that closing a GUI commits a rejected change.

Every page shown in the left navigation tree needs a `navigation` frontmatter block. The start page is the root node and must declare a title with no parent; child pages reference `index.md`. GuideME drops pages without navigation metadata from the tree, and children of such a page become unresolved orphans. `GuideNavigationResourcesTest` protects this structure.

Current chapters cover:

- first playback and placement ownership;
- Speaker and Audio Controller configuration;
- WebUI and audio library access;
- organizations, roles and archive safety;
- ownership transfer and operator recovery;
- current and proposed authorization modes;
- Semantic IDs, review state and runtime prepare/cancel behavior.

## Verification

Automated build verification must confirm that guide resources are packaged in the Forge and Fabric JARs and that ABS has no compile-time GuideME API reference. Manual Forge acceptance should verify:

1. launch with GuideME installed and run `/abs guide` as a non-OP player;
2. open every navigation entry and use full-text search;
3. use `G` from Speaker and Controller tooltips to reach their pages;
4. verify `/abs ui` links still receive normal server authorization;
5. launch Forge with `:forge:runClientNoGuideMe -Pguideme_dev_runtime=false` and confirm `/abs help` works and `/abs guide` fails clearly;
6. launch Fabric without GuideME and confirm there is no missing-mod failure.

English content and illustrated 3D scenes are follow-up documentation work. They must preserve the stable page paths so existing cross-links and item indices remain valid.

## 2026-12-23 — Standard mode / Permissions addon

ABS単体では `serverconfig/abs-authorization.toml` の `[editing] allow_edit_others`（既定 true）で通常の共同編集を制御します。閲覧・試聴・再生は両設定で認証済みプレイヤーに許可され、新規登録・設置も許可されます。詳細な組織・ROLE・grant・Library ACL・所有権移転・Dynamic Speech 審査ワークフローは任意の `abs_permissions` アドオン導入時に有効になり、単体モードの設定でアドオンの拒否を上書きしません。アドオン未導入時の詳細操作は機能なしの診断になります。既存の組織・ACL・所有者・審査状態は保持されます。詳細は `docs/authorization-addon.md` を参照してください。
