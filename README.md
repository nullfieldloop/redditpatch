# redditpatch

Companion Morphe patch bundle for the official Reddit Android app (`com.reddit.frontpage` `2026.49.0`, `versionCode 2649050`, `minSdk 32`) designed to make it look and work as close to **RIF is fun** as possible.

**Built to stack cleanly alongside [`MorpheApp/morphe-patches`](https://github.com/MorpheApp/morphe-patches)** in **Morphe Manager v2.10.2+** and **`morphe-desktop` CLI** (following the same companion-source model as `bin0culars/bin0culars-patches`).

## Usage

### Morphe Manager
1. Keep the official **`MorpheApp/morphe-patches`** source enabled (for `Clone app`, `Spoof signature`, `Hide ads`, `Disable trackers`, `Sanitize sharing links`, `Disable home feed auto-refresh`, `Disable refresh on back to exit`, etc.).
2. Add **`https://github.com/nullfieldloop/redditpatch`** as an additional patch source in **Morphe Manager → Patch sources**.
3. Patch `com.reddit.frontpage` `2026.49.0` `.apkm` — `redditpatch`'s RIF-specific patches (`Restore r/all feed`, `Compact feed density`, `Disable video autoplay`, `Persistent anonymous browsing`, `Quick anonymous toggle`, `Hide navigation clutter`, `Hide UI clutter`, `Morphe settings`, `Log exceptions`) are enabled by default with **zero overlap** against `MorpheApp/morphe-patches`.

### `morphe-desktop` CLI
```bash
java -jar morphe-desktop.jar patch \
  -p https://github.com/MorpheApp/morphe-patches -e "Clone app" \
  -p patches/build/libs/patches-0.1.0-dev.1.mpp \
  --out reddit-patched.apk \
  com.reddit.frontpage_2026.49.0.apkm
```

## Building & Verifying

```bash
./gradlew :patches:buildAndroid :patches:checkStringResources :patches:generatePatchesList :patches:test :extensions:reddit:test --no-daemon
```

## Roadmap

See [plan.md](plan.md) for the phased patch roadmap and verification plan.

## License

GNU General Public License v3.0 — see [LICENSE](LICENSE).
