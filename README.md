# robocode-robots

My Robocode robots, versioned. Gradle multi-project build, one
subproject per robot; each produces a self-contained jar named
`lucasslf.<Name>_<version>.jar` (classes + sources +
`lucasslf/<Name>.properties`) ready to drop into Robocode or upload
to a ladder.

| Robot | Version | Notes |
|---|---|---|
| Wiggins | 0.6 | Wave-surfing movement, basic radar |
| HariSeldon | 0.2.1 | Dynamic-clustering gun experiment (KdTree) |
| Bud | 1.0 | AI-built (2026): guess-factor gun + wave-surfing movement, for the AI ladder |
| Hippo | 1.0 | AI-built experiment: chaotic logistic-map movement, UCB bandit gun, phase-locked firing |

Sources recovered from the original 2012 jars, which shipped with
`robot.include.source=true`. Dodger 1.0 is not here: its jar has no
source. `ags.utils.KdTree` in HariSeldon is third-party code carried
over from the original jar.

## Build

```sh
./gradlew build
# jars land in wiggins/build/libs/ and hariseldon/build/libs/
```

Robots compile against `net.sf.robocode:robocode.api` (compile-only;
the engine provides the API at runtime) targeting Java 8 bytecode.
