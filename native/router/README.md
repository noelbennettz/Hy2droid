# libhy2router.so — the split-routing router

`app/src/main/jniLibs/<abi>/libhy2router.so` is the single module the app adds
to the tunnel path when split routing is on. Source lives in `router/` (Go,
standard library only), and the four binaries are committed with a SHA-256
manifest in `native/router/SHA256SUMS`.

## Where it sits

With split routing on, tun2socks authenticates to the router instead of the
Hysteria core:

```
TUN → libtun2socks.so (hev, no mapdns)
      → 127.0.0.1:<router port>  (SOCKS5, per-session auth)
      → libhy2router.so
           ├─ DNS interception: UDP/TCP port 53 answered locally
           ├─ rules: direct domain suffixes + direct IP CIDRs, final proxy
           ├─ DIRECT  → socket on the underlying network (same UID is
           │             excluded from the VPN by addDisallowedApplication)
           └─ PROXY   → 127.0.0.1:1080 (the core's SOCKS5, per-session auth)
```

The router receives a JSON config written by `proxy/RouterConfig.kt` to
`filesDir/router-config.json` (mode 600, deleted on teardown, excluded from
backup): listen/core endpoints and credentials, direct and proxy DNS upstreams,
the selected list ID and the final route.

DNS interception works because the app pushes real resolvers into the TUN:
queries arrive as ordinary UDP/TCP port 53 flows on the SOCKS5 association. The
router resolves listed direct domains through the underlying network's resolver
(local CDN answers) and everything else UDP-through-the-core first (TCP via the
core and direct fallbacks), caches answers by TTL, and keeps a bounded IP→domain table so a later
TCP/UDP connection to a resolved address can still match domain rules. Apps
using system Private DNS (DoT) bypass port 53; the app asks the user to confirm
that trade-off before connecting, and in that mode only IP rules and the final
route apply.

## Direct lists

`router/lists/` is embedded into the binary (`go:embed`):

| List ID | Domains | IP allocations |
| --- | --- | --- |
| `none` | — | — |
| `china` | v2fly domain-list-community `cn` | RIR stats for CN, IPv4 + IPv6 |
| `iran` | `category-ir` | RIR stats for IR, IPv4 + IPv6 |
| `russia` | `category-ru` | RIR stats for RU, IPv4 + IPv6 |

Regenerate both halves with `scripts/gen-split-lists.py` (downloads the five
RIR delegated-stats files and the domain-list-community tarball, or point it at
`--rir-dir` / `--domains-dir`). The app build can do the whole refresh with
`./gradlew assembleDebug -PupdateSplitLists` (or `HY2_UPDATE_SPLIT_LISTS=1`):
Gradle runs the generator, rebuilds all four router binaries (`ANDROID_NDK_HOME`
or an SDK/tools NDK is needed for `x86_64`), refreshes
`native/router/SHA256SUMS` and verifies before `preBuild`; normal builds stay
offline and use the committed pinned binaries. Domain data is MIT-licensed (see `NOTICE` and
`licenses/domain-list-community-LICENSE.txt`); IP allocations come from the
public RIR statistics files.

## Building and verifying

```sh
scripts/router.sh build [abi]        # cross-compile all four ABIs (or one)
scripts/router.sh verify             # manifest + 16 KB alignment check
scripts/router.sh sha256             # print the manifest
scripts/router.sh info               # sizes and LOAD alignment
```

`build` needs Go (the module targets Go 1.26) and, for `x86_64` only, an Android
NDK (`ANDROID_NDK_HOME`): Go's internal linker emits 4 KB LOAD alignment on
amd64, so x86_64 is linked through the NDK clang with
`-Wl,-z,max-page-size=16384`. That external link asks for `-lpthread`, which
bionic folds into libc, so the script passes an empty archive to satisfy the
flag; the result is an executable linked against only `libc.so` and `libdl.so`.
`arm64-v8a`, `armeabi-v7a` and `x86` are static Go binaries built with the
internal linker (arm64 is already 64 KB aligned; the 32-bit builds stay at 4 KB,
which is all 32-bit devices run). Verification enforces 16 KB alignment on the
two 64-bit ABIs. `-buildid=` is passed so the external link is reproducible: two
builds of the same tree produce byte-identical binaries for all four ABIs.

After changing `router/` or the lists, rebuild all four ABIs and refresh the
manifest:

```sh
ANDROID_NDK_HOME=/path/to/ndk scripts/router.sh build
scripts/router.sh sha256 > native/router/SHA256SUMS
scripts/router.sh verify
```

The Go tests (`cd router && go test ./...`) cover rules, DNS parsing/caching,
TCP/UDP direct and proxy flows, DNS interception and auth with an in-process
fake core and fake DNS servers.
