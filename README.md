# redditpatch

Morphe patch bundle for the official Reddit Android app (`com.reddit.frontpage` `2026.49.0`, `versionCode 2649050`) designed to make it look and work as close to **RIF is fun** as possible: ad-free, compact/classic density, minimal bottom bar, no autoplay, stripped tracking/clutter, persistent anonymous browsing with a one-tap quick toggle, and optional side-by-side clone installation.

Compatible with **Morphe Manager v2.10.2+** and **`morphe-desktop` CLI**.

## Building & Verifying

```bash
./gradlew :patches:buildAndroid :patches:checkStringResources :patches:generatePatchesList :patches:test --no-daemon
./gradlew :extensions:reddit:test --no-daemon
```

## Roadmap

See [plan.md](plan.md) for the phased patch roadmap and verification plan.

## License

GNU General Public License v3.0 — see [LICENSE](LICENSE).
