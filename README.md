# Kaser Nodes

Kaser Nodes turns a public config feed into a usable list: paste a source link, and the app
downloads the configs, groups them by protocol, and connects the one you tap. One app, one
tap, no browser handoff.

## What it does

- **Sources.** Paste any feed link. A raw `.txt` feed, a GitHub file page, or a repository page
  all work; a repository page is resolved to its published feed. Chunked feeds (`name_part2.txt`,
  `name_part3.txt`, ...) are followed automatically when the source is marked as chunked.
- **Groups.** Every config is sorted by protocol (VLESS, VMess, Trojan, Shadowsocks, Hysteria2,
  TUIC). Configs the engine cannot run still appear under Other, so they stay copyable and
  shareable.
- **Test.** Measures ping through the engine's own delay probe and speed by pulling a test
  payload through the running tunnel, then sorts fastest first.
- **Copy and share.** One tap for a single link, the server address, a whole group, or the
  system share sheet.
- **Connect.** The chosen config becomes the tunnel. No browser, no second app.
- **Daily refresh.** A background job pulls the sources again on the interval you choose, and the
  app also refreshes on open when the list is stale.

Design: green on black, no ads, no analytics, no accounts.

## Feeds

The presets use the public [FastNodes](https://github.com/rtwo2/FastNodes) feeds, which publish
plain `vless://`, `vmess://`, `trojan://` and `ss://` lines under `outputs/sub/`. Those configs
are run by other people, they have no expiry, and any of them can stop working at any moment.
That is why the test screen exists.

## Build

```sh
# JVM unit tests for the parser and the config builder
./gradlew :app:testDebugUnitTest

# arm64 release APK (needs the Android NDK and the Rust toolchain)
./gradlew -PphoneArm64=true :app:assembleRelease
```

Releases are built by `.github/workflows/release.yml`, which compiles the Rust core, signs the
APK with the repository keystore secrets, and publishes the APK plus the `update.json` manifest
the in-app updater reads.

## Licence

The tunnel engine and the Android service layer come from the AGPL-3.0
[clash-android](https://github.com/rust-proxy/clash-android) project, which embeds
[clash-rs](https://github.com/Watfaq/clash-rs). This repository keeps the same licence; see
`LICENSE`. Kaser Nodes is an independent app built on top of it.
