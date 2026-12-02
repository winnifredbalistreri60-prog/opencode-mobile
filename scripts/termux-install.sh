#!/data/data/com.termux/files/usr/bin/bash
# OpenCode Mobile: install the official OpenCode CLI into Termux (MIT).
#
# Why this is needed: Termux uses Android's Bionic libc, the official OpenCode Linux build is
# linked against glibc, and npm refuses "os: android". So we:
#   1. install Termux's own glibc (glibc-repo + glibc-runner) and patchelf,
#   2. download the official opencode-linux-<arch>.tar.gz from GitHub and check its sha256,
#   3. patch ONLY the ELF interpreter (no RPATH, it would corrupt the bundled payload),
#   4. add $PREFIX/bin/opencode, a launcher that clears LD_PRELOAD (termux-exec is a Bionic library)
#      and execs the binary directly (not through grun/ld.so, so /proc/self/exe stays opencode),
#   5. set allow-external-apps=true so OpenCode Mobile can start "opencode serve" via RUN_COMMAND.
# Re-running is safe; it also updates the binary. Env: OCM_OPENCODE_VERSION (unset or
# "latest" = highest vX.Y.Z from the GitHub API; fallback 2.4.3), OCM_SKIP_ALLOW_EXTERNAL=1
# to leave termux.properties alone.
# Do not use /releases/latest: GitHub still points that at v1.19.6 while v2.4.3 is out.
set -euo pipefail

FALLBACK_VERSION="2.4.3"
LIB_DIR="$HOME/.local/lib/opencode"
LAUNCHER="${PREFIX:-/data/data/com.termux/files/usr}/bin/opencode"
MARK="OpenCode Mobile launcher"
API_URL="https://api.github.com/repos/anomalyco/opencode/releases?per_page=20"

say() { printf '\n==> %s\n' "$*"; }
die() { printf '\nERROR: %s\n' "$*" >&2; exit 1; }

if [ -z "${PREFIX:-}" ] || [ ! -d "$PREFIX/bin" ] || ! command -v pkg >/dev/null 2>&1; then
  die "run this inside the Termux app (F-Droid or GitHub build)."
fi

case "$(uname -m)" in
  aarch64|arm64)
    ASSET="opencode-linux-arm64.tar.gz"; LOADER="ld-linux-aarch64.so.1"
    FALLBACK_SHA="6c7390a391917b0c241a1530b2efb40ac7255d9a2c49dd363f5c7dc8178adaeb" ;;
  x86_64)
    ASSET="opencode-linux-x64.tar.gz"; LOADER="ld-linux-x86-64.so.2"
    FALLBACK_SHA="1bf509e8055b00693bf14d1623fd74712a7c6c107565e2acf38044944e7535d7" ;;
  *) die "unsupported CPU $(uname -m): official OpenCode is built for arm64 and x86_64 only." ;;
esac

# Prints: version<TAB>url<TAB>digest_or_empty<TAB>sums_url_or_empty
ocm_pick_release() {
  local json="$1" asset="$2" py=""
  if command -v python3 >/dev/null 2>&1; then py=python3
  elif command -v python >/dev/null 2>&1; then py=python
  fi
  if [ -n "$py" ]; then
    printf '%s' "$json" | "$py" -c '
import json, re, sys
asset = sys.argv[1]
data = json.load(sys.stdin)
tag_re = re.compile(r"^v(\d+)\.(\d+)\.(\d+)$")
best = None
for r in data:
    if r.get("draft") or r.get("prerelease"):
        continue
    m = tag_re.match(r.get("tag_name") or "")
    if not m:
        continue
    ver = tuple(int(x) for x in m.groups())
    url = digest = sums = ""
    for a in r.get("assets") or []:
        name = a.get("name") or ""
        if name == asset:
            url = a.get("browser_download_url") or ""
            d = (a.get("digest") or "").strip()
            if d.lower().startswith("sha256:"):
                hx = d.split(":", 1)[1].strip().lower()
                if len(hx) == 64 and all(c in "0123456789abcdef" for c in hx):
                    digest = hx
        if name in ("SHA256SUMS", "SHA256SUMS.txt", "checksums.txt", "sha256sums.txt"):
            sums = a.get("browser_download_url") or ""
    if not url:
        continue
    if best is None or ver > best[0]:
        best = (ver, m.group(0)[1:], url, digest, sums)
if not best:
    sys.exit(2)
_, version, url, digest, sums = best
sys.stdout.write(version + "\t" + url + "\t" + digest + "\t" + sums + "\n")
' "$asset"
    return $?
  fi
  printf '%s' "$json" | awk -v asset="$asset" '
    function jstr(s, key,   p, rest) {
      p = index(s, "\"" key "\"")
      if (!p) return ""
      rest = substr(s, p + length(key) + 2)
      if (match(rest, /^[[:space:]]*:[[:space:]]*"/)) {
        rest = substr(rest, RSTART + RLENGTH)
        if (match(rest, /^[^"]*/)) return substr(rest, 1, RLENGTH)
      }
      return ""
    }
    function vnum(v,   n, a) {
      n = split(v, a, ".")
      if (n != 3) return 0
      return a[1]*1000000 + a[2]*1000 + a[3]
    }
    function flag_true(s, key) {
      if (index(s, "\"" key "\":true") || index(s, "\"" key "\": true")) return 1
      return 0
    }
    BEGIN { RS="\"tag_name\"" }
    NR == 1 { next }
    {
      s = $0
      sub(/^[[:space:]]*:[[:space:]]*/, "", s)
      if (match(s, /^"v[0-9]+\.[0-9]+\.[0-9]+"/)) ver = substr(s, RSTART+2, RLENGTH-3)
      else next
      apos = index(s, "\"assets\"")
      head = apos ? substr(s, 1, apos) : s
      if (flag_true(head, "draft") || flag_true(head, "prerelease")) next
      rest = apos ? substr(s, apos) : s
      key = "\"name\":\"" asset "\""
      key2 = "\"name\": \"" asset "\""
      pos = index(rest, key)
      if (!pos) pos = index(rest, key2)
      if (!pos) next
      chunk = substr(rest, pos, 3000)
      url = jstr(chunk, "browser_download_url")
      if (url == "") next
      digest = jstr(chunk, "digest")
      hx = ""
      if (digest ~ /^[Ss][Hh][Aa]256:/) {
        hx = tolower(substr(digest, index(digest, ":") + 1))
        if (length(hx) != 64) hx = ""
      }
      sums = ""
      for (i = 1; i <= 4; i++) {
        names[1] = "SHA256SUMS"; names[2] = "SHA256SUMS.txt"; names[3] = "checksums.txt"; names[4] = "sha256sums.txt"
      }
      for (i = 1; i <= 4; i++) {
        nkey = "\"name\":\"" names[i] "\""
        nkey2 = "\"name\": \"" names[i] "\""
        np = index(rest, nkey)
        if (!np) np = index(rest, nkey2)
        if (!np) continue
        sums = jstr(substr(rest, np, 3000), "browser_download_url")
        if (sums != "") break
      }
      n = vnum(ver)
      if (n > bestn) { bestn = n; bestv = ver; bestu = url; bestd = hx; bests = sums }
    }
    END {
      if (bestv == "") exit 2
      printf "%s\t%s\t%s\t%s\n", bestv, bestu, bestd, bests
    }
  '
}

APT_OPTS=(-y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold)
export DEBIAN_FRONTEND=noninteractive

GLIBC_LOADER="$PREFIX/glibc/lib/$LOADER"
# "command -v" is not enough: on a fresh Termux bootstrap a new patchelf can fail
# with "CANNOT LINK EXECUTABLE ... _ZNSt6__ndk113__hash_memory" because libc++ is older.
tools_ok() {
  [ -x "$GLIBC_LOADER" ] && patchelf --version >/dev/null 2>&1 && curl --version >/dev/null 2>&1
}
if tools_ok; then
  say "glibc, patchelf and curl are already installed"
else
  say "Installing glibc-repo (Termux glibc packages)"
  apt-get update || pkg update
  apt-get install "${APT_OPTS[@]}" glibc-repo
  say "Installing glibc-runner, patchelf, curl (and current libc++)"
  apt-get update
  apt-get install "${APT_OPTS[@]}" glibc-runner patchelf curl tar coreutils libc++
  if ! tools_ok; then
    say "patchelf/curl still do not start: upgrading Termux packages (pkg upgrade)"
    apt-get "${APT_OPTS[@]}" full-upgrade
  fi
  tools_ok || die "patchelf or curl does not start even after pkg upgrade; run 'pkg upgrade' in Termux and retry."
fi
[ -x "$GLIBC_LOADER" ] || die "glibc loader not found at $GLIBC_LOADER (pkg install glibc-repo glibc-runner)."

OC_VERSION=""
API_DIGEST=""
API_SUMS=""
WANT="${OCM_OPENCODE_VERSION:-latest}"
if [ -z "$WANT" ] || [ "$WANT" = "latest" ]; then
  if JSON="$(curl -fsSL --retry 3 --retry-delay 2 -H "Accept: application/vnd.github+json" -H "User-Agent: OpenCode-Mobile" "$API_URL")" \
     && PICK="$(ocm_pick_release "$JSON" "$ASSET")"; then
    OC_VERSION="$(printf '%s\n' "$PICK" | awk -F'\t' '{print $1}')"
    API_DIGEST="$(printf '%s\n' "$PICK" | awk -F'\t' '{print $3}')"
    API_SUMS="$(printf '%s\n' "$PICK" | awk -F'\t' '{print $4}')"
    say "GitHub API: latest OpenCode is $OC_VERSION"
  else
    OC_VERSION="$FALLBACK_VERSION"
    say "GitHub API unavailable, using fallback OpenCode $FALLBACK_VERSION"
  fi
else
  OC_VERSION="$WANT"
fi

TMP="$(mktemp -d "${TMPDIR:-$PREFIX/tmp}/ocm-install.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
BASE="https://github.com/anomalyco/opencode/releases/download/v$OC_VERSION"

EXPECTED="${API_DIGEST:-}"
if [ -z "$EXPECTED" ] && [ "$OC_VERSION" = "$FALLBACK_VERSION" ]; then
  EXPECTED="$FALLBACK_SHA"
fi
if [ -z "$EXPECTED" ]; then
  SUMS_URL="${API_SUMS:-$BASE/SHA256SUMS}"
  curl -fsSL --retry 3 -o "$TMP/SHA256SUMS" "$SUMS_URL" || die "cannot download SHA256SUMS for v$OC_VERSION"
  EXPECTED="$(awk -v f="$ASSET" '$2==f || $2=="*"f {print $1}' "$TMP/SHA256SUMS" | head -n1)"
  [ -n "$EXPECTED" ] || die "$ASSET is not listed in SHA256SUMS"
fi

say "Downloading OpenCode $OC_VERSION ($ASSET, about 120 MB)"
curl -fL --retry 3 --retry-delay 3 -o "$TMP/$ASSET" "$BASE/$ASSET"
ACTUAL="$(sha256sum "$TMP/$ASSET" | cut -d' ' -f1)"
[ "$ACTUAL" = "$EXPECTED" ] || die "sha256 mismatch for $ASSET: got $ACTUAL, expected $EXPECTED"
echo "sha256 ok: $ACTUAL"

say "Unpacking to $LIB_DIR"
rm -rf "$LIB_DIR.new"
mkdir -p "$LIB_DIR.new"
tar -xzf "$TMP/$ASSET" -C "$LIB_DIR.new"
[ -f "$LIB_DIR.new/opencode" ] || die "archive has no opencode binary"
say "Patching the ELF interpreter only -> $GLIBC_LOADER"
patchelf --set-interpreter "$GLIBC_LOADER" "$LIB_DIR.new/opencode"
[ "$(patchelf --print-interpreter "$LIB_DIR.new/opencode")" = "$GLIBC_LOADER" ] || die "patchelf did not set the interpreter"
chmod 755 "$LIB_DIR.new/opencode"
rm -rf "$LIB_DIR.old"
if [ -d "$LIB_DIR" ]; then mv "$LIB_DIR" "$LIB_DIR.old"; fi
mv "$LIB_DIR.new" "$LIB_DIR"
rm -rf "$LIB_DIR.old"

say "Creating the launcher $LAUNCHER"
if [ -e "$LAUNCHER" ] && ! grep -q "$MARK" "$LAUNCHER" 2>/dev/null; then
  BAK="$LAUNCHER.bak-$(date +%Y%m%d%H%M%S)"
  mv "$LAUNCHER" "$BAK"
  echo "previous $LAUNCHER saved as $BAK"
fi
cat > "$LAUNCHER" <<'LAUNCHER_EOF'
#!/data/data/com.termux/files/usr/bin/bash
# OpenCode Mobile launcher: runs the glibc build of OpenCode in Termux.
# LD_PRELOAD (termux-exec) is a Bionic library and breaks the glibc loader, so drop it.
unset LD_PRELOAD
exec "${HOME:-/data/data/com.termux/files/home}/.local/lib/opencode/opencode" "$@"
LAUNCHER_EOF
chmod 755 "$LAUNCHER"

if [ "${OCM_SKIP_ALLOW_EXTERNAL:-0}" != "1" ]; then
  say "Allowing OpenCode Mobile to run commands in Termux (allow-external-apps=true)"
  PROPS="$HOME/.termux/termux.properties"
  mkdir -p "$HOME/.termux"
  touch "$PROPS"
  if ! grep -Eq '^[[:space:]]*allow-external-apps[[:space:]]*=[[:space:]]*true[[:space:]]*$' "$PROPS"; then
    sed -i -E '/^[[:space:]]*allow-external-apps[[:space:]]*=/d' "$PROPS"
    echo "allow-external-apps=true" >> "$PROPS"
  fi
  termux-reload-settings >/dev/null 2>&1 || true
fi

say "Checking: opencode --version"
set +e
VER="$(timeout 120 "$LAUNCHER" --version 2>&1)"; RC=$?
set -e
if [ "$RC" -ne 0 ]; then
  if [ "$RC" -eq 159 ]; then
    die "opencode --version was killed by SIGSYS (exit 159): Android's seccomp filter blocks a system call
used by the glibc loader. This is known on x86_64 Android (emulators, some Chromebooks); OpenCode in
Termux is supported on arm64 phones. Use the built-in mode of OpenCode Mobile instead.
$VER"
  fi
  die "opencode --version failed (exit $RC):
$VER"
fi
echo "$VER"

cat <<'DONE'

Done. OpenCode is installed in Termux.
Next: open OpenCode Mobile -> App settings -> Mode: Termux, allow "Run commands in Termux",
then tap Start.
Uninstall: rm -rf ~/.local/lib/opencode $PREFIX/bin/opencode

Готово. OpenCode установлен в Termux.
Дальше: OpenCode Mobile -> Настройки приложения -> Режим: Termux, разрешите «запускать команды
в Termux» и нажмите «Запустить».
DONE
