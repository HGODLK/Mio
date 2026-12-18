#!/usr/bin/env bash
# Modified for DeskOne: derived from dsh-go 5f65097 runtime/build-runtime.sh (AGPL-3.0-only).
# Builds DeskOne's Linux runtime for Android: Ubuntu Base + Node.js + Ubuntu user tools +
# the standalone agent-host (zero npm dependencies). It never downloads or patches DSH and
# never ships the old bridge, pnpm or runtime/patches; those are installed on demand later.
#
#   runtime/build-runtime.sh                    # both ABIs (x86_64 first)
#   runtime/build-runtime.sh arm64-v8a          # one ABI
#   RUNTIME_LAYERS=1 runtime/build-runtime.sh   # base + engine layers (schema 2)
#   COMPRESS=gz runtime/build-runtime.sh        # .tar.gz instead of .tar.xz
#   RUNTIME_OUT=/path runtime/build-runtime.sh  # stage outside runtime/out
#
# Run on an x86_64 Linux host (or x86_64 Git Bash with the tools below); foreign binaries are
# treated as data and never executed. Output:
#   runtime/out/<abi>/assets/runtime/{manifest.json,rootfs-<abi>.tar.xz}
#   runtime/out/<abi>/jniLibs/<abi>/lib{proot,proot-loader,talloc,android-shmem}.so
#   runtime/out/<abi>/build-report.json
set -euo pipefail

HERE="$(CDPATH= cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CACHE="$HERE/.cache"
WORK="$HERE/.work"
OUT="${RUNTIME_OUT:-$HERE/out}"
RUNTIME_LAYERS="${RUNTIME_LAYERS:-0}"
BASE_LAYER_CACHE="${BASE_LAYER_CACHE:-$CACHE/base-layers}"
LOCKS="$HERE/locks"
PY=(python3 -I "$HERE/lib/rtbuild.py")

RUNTIME_REVISION="${RUNTIME_REVISION:-r2}"
NODE_VERSION="${NODE_VERSION:-24.22.3}"
UBUNTU_VERSION="${UBUNTU_VERSION:-24.04.5}"
AGENT_HOST_VERSION="$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["version"])' "$HERE/agent-host/package.json" | tr -d '\r')"
PROOT_VERSION="5.1.107.105"
TALLOC_VERSION="2.5.0"
SHMEM_VERSION="0.7"
# 预装工具全部来自 Ubuntu 24.04 官方源（main + universe，依赖递归解析）。python3-pip/venv
# 和 ripgrep 等位于 universe；不在这里塞任何编译器或 Java/Go/Rust 工具链。
UBUNTU_EXTRA="${UBUNTU_EXTRA:-tzdata ca-certificates git python3 python3-pip python3-venv ripgrep curl jq unzip openssh-client}"
COMPRESS="${COMPRESS:-xz}"
XZ_PRESET="${XZ_PRESET:-6}"
XZ_THREADS="${XZ_THREADS:-4}"
SOURCE_DATE_EPOCH="${SOURCE_DATE_EPOCH:-1767225600}"

UBUNTU_MIRROR="https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/24.04/release"
NODE_MIRROR="https://npmmirror.com/mirrors/node"
TERMUX_REPO="https://packages.termux.dev/apt/termux-main"
UBUNTU_ARCHIVE_AMD64="${UBUNTU_ARCHIVE_AMD64:-https://mirrors.huaweicloud.com/ubuntu}"
UBUNTU_ARCHIVE_ARM64="${UBUNTU_ARCHIVE_ARM64:-https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports}"
UBUNTU_DEB_FALLBACK="https://launchpad.net/ubuntu/+archive/primary/+files"

# sha256 pins from the upstream runtime and Ubuntu/Node/Termux release checksums.
declare -A PIN=(
  [ubuntu-base-24.04.5-base-arm64.tar.gz]=a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2
  [ubuntu-base-24.04.5-base-amd64.tar.gz]=e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86
  [node-v24.22.3-linux-arm64.tar.xz]=6e51a2ada00f0011cc266f65d98922b403d7ad88f809ca2aa615a5fe1ce6e86c
  [node-v24.22.3-linux-x64.tar.xz]=4f2b175a6d53a5c617a80dba2676238a0688cef28c6da4eba35c7d844e66fcfb
  [proot_5.1.107.105_aarch64.deb]=da329490a50b9708d3be17357013cb3cd1c20b84c1849b51d437cb19ea2b1439
  [proot_5.1.107.105_x86_64.deb]=34ffe5451db21351365202c4932b0713d668628c34aad4a04046fe2dacc9e388
  [libtalloc_2.5.0_aarch64.deb]=556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7
  [libtalloc_2.5.0_x86_64.deb]=b8c6d95f20075dc1f9ec6573575b2444e8d526e48e0d8d6d5cf4e071e6e06530
  [libandroid-shmem_0.7_aarch64.deb]=0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6
  [libandroid-shmem_0.7_x86_64.deb]=ffa9e4c87467b158b148d0ff92dda796aa038276c2075af3269cdcdb06f25797
  [proot-v5.1.107.105.zip]=d41ccba799f2998b19f13b89cf1bcc756cdd1f264f8d74f41fbf6bcf77990971
)

log() { printf '[runtime %s] %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
die() { printf '[runtime] error: %s\n' "$*" >&2; exit 1; }
sha256() { sha256sum "$1" | cut -d' ' -f1; }

case "$RUNTIME_LAYERS" in 0|1) ;; *) die "RUNTIME_LAYERS must be 0 or 1" ;; esac
for tool in curl sha256sum python3 tar xz file openssl; do
  command -v "$tool" >/dev/null || die "missing host tool: $tool"
done

fetch() { # url dest [sha256] [fallback-url]
  local url="$1" dest="$2" want="${3:-}" fallback="${4:-}" candidate got
  mkdir -p "$(dirname "$dest")"
  if [[ -f "$dest" && -n "$want" && "$(sha256 "$dest")" == "$want" ]]; then return 0; fi
  if [[ -f "$dest" && -z "$want" ]]; then return 0; fi
  for candidate in "$url" "$fallback"; do
    [[ -n "$candidate" ]] || continue
    log "download $candidate"
    if curl -fL --retry 3 --retry-delay 2 --connect-timeout 20 -sS -o "$dest.part" "$candidate"; then
      if [[ -z "$want" ]]; then mv "$dest.part" "$dest"; return 0; fi
      got="$(sha256 "$dest.part")" || { rm -f "$dest.part"; die "cannot checksum $dest"; }
      [[ "$got" == "$want" ]] || { rm -f "$dest.part"; die "sha256 mismatch for $dest: got $got want $want"; }
      mv "$dest.part" "$dest"; return 0
    fi
  done
  rm -f "$dest.part"
  die "download failed for $dest"
}

ubuntu_base() {
  local arch="$1" name="ubuntu-base-${UBUNTU_VERSION}-base-$1.tar.gz" dir="$CACHE/ubuntu/$UBUNTU_VERSION"
  local pin="${PIN[$name]:-}"
  if [[ -z "$pin" ]]; then
    fetch "$UBUNTU_MIRROR/SHA256SUMS" "$dir/SHA256SUMS"
    pin="$(awk -v f="$name" '{n=$2; sub(/^\*/,"",n); if (n==f) print $1}' "$dir/SHA256SUMS")"
    [[ -n "$pin" ]] || die "$name not listed in SHA256SUMS"
  fi
  fetch "$UBUNTU_MIRROR/$name" "$dir/$name" "$pin"; printf '%s' "$dir/$name"
}

node_dist() {
  local name="node-v${NODE_VERSION}-linux-$1.tar.xz" dir="$CACHE/node/v$NODE_VERSION"
  local pin="${PIN[$name]:-}"
  if [[ -z "$pin" ]]; then
    fetch "$NODE_MIRROR/v$NODE_VERSION/SHASUMS256.txt" "$dir/SHASUMS256.txt"
    pin="$(awk -v f="$name" '$2==f {print $1}' "$dir/SHASUMS256.txt")"
    [[ -n "$pin" ]] || die "$name not listed in SHASUMS256.txt"
  fi
  fetch "$NODE_MIRROR/v$NODE_VERSION/$name" "$dir/$name" "$pin"; printf '%s' "$dir/$name"
}

termux_deb() {
  local pkg="$1" ver="$2" arch="$3" name="$1_$2_$3.deb" dest="$CACHE/termux/$1_$2_$3.deb" file pool
  local pin="${PIN[$name]:-}"
  if [[ -n "$pin" ]]; then
    pool="${pkg:0:1}"; [[ "$pkg" != lib* ]] || pool="${pkg:0:4}"
    file="pool/main/$pool/$pkg/$name"
  else
    local idx="$CACHE/termux/Packages-$arch" rec
    fetch "$TERMUX_REPO/dists/stable/main/binary-$arch/Packages" "$idx.new" && mv "$idx.new" "$idx"
    rec="$(awk -v RS= -v p="$pkg" -v v="$ver" '$0 ~ "(^|\n)Package: " p "\n" && $0 ~ "\nVersion: " v "\n"' "$idx")"
    [[ -n "$rec" ]] || die "Termux index has no $pkg $ver for $arch"
    file="$(sed -n 's/^Filename: //p' <<<"$rec")"; pin="$(sed -n 's/^SHA256: //p' <<<"$rec")"
  fi
  fetch "$TERMUX_REPO/$file" "$dest" "$pin"; printf '%s' "$dest"
}

ubuntu_extra_debs() { # arch base -> one deb path per line
  local arch="$1" base="$2" mirror suite comp want idxdir
  local lock="$LOCKS/ubuntu-noble-$arch.json"
  [[ "$arch" == amd64 ]] && mirror="$UBUNTU_ARCHIVE_AMD64" || mirror="$UBUNTU_ARCHIVE_ARM64"
  if [[ ! -f "$lock" || "${UPDATE_DEB_LOCK:-0}" == 1 ]] || \
     ! python3 -I -c 'import json,sys; sys.exit(json.load(open(sys.argv[1]))["want"] != sys.argv[2].split())' "$lock" "$UBUNTU_EXTRA"; then
    command -v gpgv >/dev/null || die "gpgv is required to verify Ubuntu archive metadata"
    idxdir="$CACHE/ubuntu/dists-$arch"; rm -rf "$idxdir"; mkdir -p "$idxdir"
    python3 -I - "$base" "$idxdir/archive-keyring.gpg" <<'PYEOF'
import sys, tarfile
with tarfile.open(sys.argv[1], "r:gz") as t:
    for m in t:
        if m.name.lstrip("./") == "usr/share/keyrings/ubuntu-archive-keyring.gpg":
            open(sys.argv[2], "wb").write(t.extractfile(m).read()); break
    else:
        sys.exit("keyring not found in base tarball")
PYEOF
    local -a indexes=()
    for suite in noble noble-updates noble-security; do
      fetch "$mirror/dists/$suite/InRelease" "$idxdir/$suite.InRelease"
      gpgv --keyring "$idxdir/archive-keyring.gpg" "$idxdir/$suite.InRelease" 2>/dev/null \
        || die "InRelease signature check failed for $suite"
      # main 里没有 ripgrep/python3-pip 等；universe 也必须验签并加入依赖解析。
      for comp in main universe; do
        local rel="$comp/binary-$arch/Packages.xz"
        want="$(awk -v f="$rel" '/^SHA256:/{s=1;next} /^[A-Za-z]/{s=0} s && $3==f {print $1}' "$idxdir/$suite.InRelease")"
        [[ -n "$want" ]] || die "no $rel hash for $suite (need signed InRelease)"
        fetch "$mirror/dists/$suite/$rel" "$idxdir/$suite-$comp.Packages.xz" "$want"
        indexes+=(--packages "$idxdir/$suite-$comp.Packages.xz")
      done
    done
    mkdir -p "$LOCKS"
    # shellcheck disable=SC2086
    "${PY[@]}" resolve-debs --base "$base" --arch "$arch" "${indexes[@]}" --want $UBUNTU_EXTRA --out "$lock" >&2
  fi
  python3 -I -c 'import json,sys; [print(p["filename"], p["sha256"]) for p in json.load(open(sys.argv[1]))["packages"]]' "$lock" |
  while read -r file sum; do
    # Windows 上的 Python 会输出 CRLF；校验和不能带 \r。
    sum="${sum%$'\r'}"
    fetch "$mirror/$file" "$CACHE/ubuntu/debs/$(basename "$file")" "$sum" "$UBUNTU_DEB_FALLBACK/$(basename "$file")"
    printf '%s\n' "$CACHE/ubuntu/debs/$(basename "$file")"
  done
}

build_abi() {
  local abi="$1" ubuntu_arch node_arch termux_arch elf_name
  case "$abi" in
    arm64-v8a) ubuntu_arch=arm64; node_arch=arm64; termux_arch=aarch64; elf_name="ARM aarch64" ;;
    x86_64) ubuntu_arch=amd64; node_arch=x64; termux_arch=x86_64; elf_name="x86-64" ;;
    *) die "unknown ABI $abi (use arm64-v8a or x86_64)" ;;
  esac
  log "=== $abi ==="
  local work="$WORK/$abi" out="$OUT/$abi"
  local assets="$out/assets/runtime" jni="$out/jniLibs/$abi"
  mkdir -p "$work"; rm -rf "$out"; mkdir -p "$assets/licenses" "$jni"

  local base node proot_deb talloc_deb shmem_deb proot_src
  base="$(ubuntu_base "$ubuntu_arch")"
  node="$(node_dist "$node_arch")"
  ubuntu_extra_debs "$ubuntu_arch" "$base" > "$work/extra-debs.txt"
  local -a extra_debs=(); mapfile -t extra_debs < "$work/extra-debs.txt"
  [[ ${#extra_debs[@]} -gt 0 ]] || die "Ubuntu package resolution produced nothing"
  proot_deb="$(termux_deb proot "$PROOT_VERSION" "$termux_arch")"
  talloc_deb="$(termux_deb libtalloc "$TALLOC_VERSION" "$termux_arch")"
  shmem_deb="$(termux_deb libandroid-shmem "$SHMEM_VERSION" "$termux_arch")"
  proot_src="$CACHE/termux/proot-v$PROOT_VERSION.zip"
  fetch "https://github.com/termux/proot/archive/v$PROOT_VERSION.zip" "$proot_src" "${PIN[proot-v5.1.107.105.zip]:-}"

  # jniLibs: Termux proot binaries renamed lib*.so for Android packaging.
  local debx="$work/debs" d tprefix orig_proot orig_talloc
  rm -rf "$debx"
  for d in "$proot_deb" "$talloc_deb" "$shmem_deb"; do "${PY[@]}" deb-extract "$d" "$debx"; done
  tprefix="$debx/data/data/com.termux/files/usr"
  cp "$tprefix/bin/proot" "$jni/libproot.so"
  cp "$tprefix/libexec/proot/loader" "$jni/libproot-loader.so"
  cp "$tprefix/lib/libtalloc.so.$TALLOC_VERSION" "$jni/libtalloc.so"
  cp "$tprefix/lib/libandroid-shmem.so" "$jni/libandroid-shmem.so"
  orig_proot="$(sha256 "$jni/libproot.so")"; orig_talloc="$(sha256 "$jni/libtalloc.so")"
  "${PY[@]}" patch-dynstr "$jni/libproot.so" libtalloc.so.2 libtalloc.so >&2
  "${PY[@]}" patch-dynstr "$jni/libtalloc.so" libtalloc.so.2 libtalloc.so >&2
  chmod 0755 "$jni"/*.so
  "${PY[@]}" elf-info "$jni"/*.so > "$work/jni-elf.json"
  python3 -I - "$jni" "$work/jni-elf.json" "$work/jnilibs.json" "$PROOT_VERSION" "$TALLOC_VERSION" "$SHMEM_VERSION" "$(basename "$proot_deb")" "$(basename "$talloc_deb")" "$(basename "$shmem_deb")" "$orig_proot" "$orig_talloc" <<'PYEOF'
import hashlib, json, os, sys
jni, elf, out, pv, tv, sv, pd, td, sd, op, ot = sys.argv[1:12]
info = json.load(open(elf))
meta = {"libproot.so": ("proot", pv, pd, "usr/bin/proot", "DT_NEEDED libtalloc.so.2 -> libtalloc.so", op),
        "libproot-loader.so": ("proot", pv, pd, "usr/libexec/proot/loader", None, None),
        "libtalloc.so": ("libtalloc", tv, td, "usr/lib/libtalloc.so." + tv, "DT_SONAME libtalloc.so.2 -> libtalloc.so", ot),
        "libandroid-shmem.so": ("libandroid-shmem", sv, sd, "usr/lib/libandroid-shmem.so", None, None)}
res = {}
for name, (pkg, ver, deb, inner, patch, orig) in meta.items():
    path = os.path.join(jni, name); e = info.get(path) or info[path.replace("\\", "/")]
    res[name] = {"sha256": hashlib.sha256(open(path, "rb").read()).hexdigest(), "bytes": os.path.getsize(path),
                 "source": "termux-main %s %s (%s:/data/data/com.termux/files/%s)" % (pkg, ver, deb, inner),
                 "patch": patch, "originalSha256": orig, "machine": e["machine"], "type": e["type"],
                 "needed": e.get("needed"), "soname": e.get("soname"), "minLoadAlign": e["minLoadAlign"]}
json.dump(res, open(out, "w"), indent=2)
PYEOF
  python3 -I - "$proot_src" "$assets/licenses/proot-COPYING.txt" <<'PYEOF'
import sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
name = next(n for n in z.namelist() if n.endswith("/COPYING") and n.count("/") == 1)
open(sys.argv[2], "wb").write(z.read(name))
PYEOF
  cp "$debx/data/data/com.termux/files/usr/share/doc/libandroid-shmem/copyright" "$assets/licenses/libandroid-shmem-copyright.txt"
  sed -n '1,/\*\//p' "$tprefix/include/talloc.h" > "$assets/licenses/libtalloc-notice.txt"
  cp "$HERE/agent-host/LICENSE" "$assets/licenses/agent-host-AGPL-3.0.txt"
  cp "$HERE/../LICENSE" "$assets/licenses/DeskOne-AGPL-3.0.txt"

  local inputs_sha runtime_version versions
  inputs_sha="$( {
      echo "$RUNTIME_REVISION $abi $AGENT_HOST_VERSION $NODE_VERSION $UBUNTU_VERSION $COMPRESS $XZ_PRESET $XZ_THREADS $SOURCE_DATE_EPOCH $RUNTIME_LAYERS"
      sha256 "$base"; sha256 "$node"; sha256sum "${extra_debs[@]}" | cut -d' ' -f1
      sha256 "$proot_deb"; sha256 "$talloc_deb"; sha256 "$shmem_deb"
      sha256 "$HERE/build-runtime.sh"; sha256 "$HERE/lib/rtbuild.py"
      while IFS= read -r file; do sha256 "$file"; done < <(find "$HERE/agent-host" -type f | sort)
    } | sha256sum | cut -c1-12 )"
  runtime_version="${RUNTIME_REVISION}-agenthost${AGENT_HOST_VERSION}-node${NODE_VERSION}-ubuntu${UBUNTU_VERSION}-${inputs_sha}"
  local runtime_info
  runtime_info="$(printf '{"runtimeVersion":"%s","abi":"%s","agentHost":"%s","ubuntuVersion":"%s","prootVersion":"%s"}' \
    "$runtime_version" "$abi" "$AGENT_HOST_VERSION" "$UBUNTU_VERSION" "$PROOT_VERSION")"

  local -a archives=("$assets/rootfs-$abi.tar.$COMPRESS") archive_args=(--out "${archives[0]}")
  if [[ "$RUNTIME_LAYERS" == 1 ]]; then
    archives=("$assets/base-$abi.tar.$COMPRESS" "$assets/engine-$abi.tar.$COMPRESS")
    archive_args=(--base-out "${archives[0]}" --engine-out "${archives[1]}" --base-cache "$BASE_LAYER_CACHE")
  fi
  log "assembling rootfs ($COMPRESS, layers=$RUNTIME_LAYERS)"
  "${PY[@]}" assemble --abi "$abi" --base "$base" --node "$node" --agent-host "$HERE/agent-host" \
    "${archive_args[@]}" --report "$out/build-report.json" --runtime-info "$runtime_info" \
    --compress "$COMPRESS" --xz-preset "$XZ_PRESET" --threads "$XZ_THREADS" --epoch "$SOURCE_DATE_EPOCH" \
    "${extra_debs[@]/#/--deb=}"

  versions="$(printf '{"runtimeVersion":"%s","agentHostVersion":"%s","nodeVersion":"%s","ubuntuVersion":"%s","prootVersion":"%s","tallocVersion":"%s","androidShmemVersion":"%s","build":{"inputsSha256_12":"%s","ubuntuBaseSha256":"%s","nodeSha256":"%s","sourceDateEpoch":%s}}' \
    "$runtime_version" "$AGENT_HOST_VERSION" "$NODE_VERSION" "$UBUNTU_VERSION" "$PROOT_VERSION" "$TALLOC_VERSION" "$SHMEM_VERSION" \
    "$inputs_sha" "$(sha256 "$base")" "$(sha256 "$node")" "$SOURCE_DATE_EPOCH")"
  "${PY[@]}" manifest --abi "$abi" --report "$out/build-report.json" --jnilibs "$work/jnilibs.json" \
    --versions "$versions" --out "$assets/manifest.json" >&2

  local f bad=0
  for f in "$jni"/*.so; do
    file -b "$f" | grep -q "$elf_name" || { log "ABI mismatch: $f: $(file -b "$f")"; bad=1; }
  done
  python3 -I - "$out/build-report.json" "$abi" <<'PYEOF' || bad=1
import json, sys
r = json.load(open(sys.argv[1])); want = {"arm64-v8a": "aarch64", "x86_64": "x86-64"}[sys.argv[2]]
wrong = [e["path"] for e in r["elf"] if e["machine"] != want]
print("rootfs ELF objects: %d, wrong-arch: %d, warnings: %d" % (len(r["elf"]), len(wrong), len(r["warnings"])), file=sys.stderr)
sys.exit(1 if wrong else 0)
PYEOF
  [[ "$bad" == 0 ]] || die "ABI verification failed for $abi"
  log "$abi done: $(du -ch "${archives[@]}" | tail -n1 | cut -f1) archive total, version $runtime_version"
}

write_index() {
  python3 -I - "$OUT" <<'PYEOF'
import json, os, sys
out = sys.argv[1]
index = {"schema": 1, "abis": {}}
for abi in ("x86_64", "arm64-v8a"):
    p = os.path.join(out, abi, "assets", "runtime", "manifest.json")
    if not os.path.isfile(p):
        continue
    m = json.load(open(p))
    row = {k: m.get(k) for k in ("runtimeVersion", "rootfs", "rootfsSha256", "rootfsBytes", "uncompressedBytes",
                                  "entries", "agentHostVersion", "nodeVersion", "ubuntuVersion", "prootVersion")}
    row["jniLibs"] = {n: {"sha256": v["sha256"], "bytes": v["bytes"]} for n, v in m["jniLibs"].items()}
    if m.get("schema", 1) == 2:
        index["schema"] = 2
        for key in ("rootfs", "rootfsSha256"):
            row.pop(key, None)
        row.update({key: m[key] for key in ("schema", "layers", "baseCompatibility", "upgrade", "tarBytes")})
    index["abis"][abi] = row
json.dump(index, open(os.path.join(out, "manifest.json"), "w"), indent=2)
print("wrote " + os.path.join(out, "manifest.json"))
PYEOF
}

main() {
  local -a abis=("$@")
  [[ ${#abis[@]} -gt 0 ]] || abis=(x86_64 arm64-v8a)
  mkdir -p "$CACHE" "$WORK" "$OUT"
  local abi
  for abi in "${abis[@]}"; do build_abi "$abi"; done
  write_index
}
main "$@"
