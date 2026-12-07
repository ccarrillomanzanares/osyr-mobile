# OSYR for phones

An Android app with the [OSYR](https://github.com/ccarrillomanzanares/osyr) assistant and the
[Falken](https://github.com/AI-CCMAI/falken) applications, under the same rules as OSYR on the laptop. It is an
ordinary app: it changes nothing in the phone's system.

Early work. The plan, the decisions and the status are in [docs/PLAN.md](docs/PLAN.md).

## Building (Linux, command line)

JDK 17 and the Android SDK (platform 36, build tools 36, NDK 28.2.13676358) with `sdk.dir` in `local.properties`.

```sh
scripts/diag-token.sh      # the problem report's upload token from ~/osyr/local/diag.token into local/ (gitignored)
scripts/fetch-python.sh     # Python 3.14 for Android (python.org) and tzdata, checked by sha256
scripts/falken-sync.sh      # the Falken host and applications, from OSYR's synced copy
./gradlew assembleDebug
```

MIT licence, as OSYR.
