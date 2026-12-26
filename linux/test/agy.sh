#!/bin/sh
# Antigravity's script (linux/maya-agy) with stand-ins for the network, glibc's loader and agy: what it installs, what
# it refuses, and that a failed or a foreign update never leaves agy broken. Run by run.sh, or alone.
cd "$(dirname "$0")" || exit 2
A=${MAYA_AGY_SCRIPT:-$PWD/../maya-agy}
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
export MAYA_AGY_DIR="$T/v" NET="$T/net"
G=$MAYA_AGY_DIR/glibc
mkdir -p "$T/bin" "$NET" "$G"
# the loader: "--argv0 agy --library-path <folder> <program> [arguments]"
printf '#!/bin/sh\nshift 4\np=$1; shift\nexec sh "$p" "$@"\n' > "$G/ld-linux-aarch64.so.1"
chmod 755 "$G/ld-linux-aarch64.so.1"
cp "$G/ld-linux-aarch64.so.1" "$MAYA_AGY_DIR/loader"
for f in libc.so.6 libm.so.6 libpthread.so.0 libdl.so.2 librt.so.1 libresolv.so.2; do echo x > "$G/$f"; done
# curl: the manifest from $NET/manifest, the release from $NET/agy.tgz (counted)
cat > "$T/bin/curl" <<'EOC'
#!/bin/sh
out=""; url=""
while [ $# -gt 0 ]; do case $1 in -o) out=$2; shift ;; -*) ;; *) url=$1 ;; esac; shift; done
case $url in
  */manifests/linux_arm64.json) cat "$NET/manifest" ;;
  https://example.invalid/agy.tgz) echo x >> "$NET/downloads"; cp "$NET/agy.tgz" "$out" ;;
  *) exit 22 ;;
esac
EOC
chmod 755 "$T/bin/curl"
PATH=$T/bin:$PATH
release() { # release <version> <agy's own script> [hash]
  printf '%s\n' "$2" > "$T/antigravity"
  tar czf "$NET/agy.tgz" -C "$T" antigravity
  printf '{\n  "version": "%s",\n  "url": "https://example.invalid/agy.tgz",\n  "sha512": "%s"\n}\n' "$1" \
    "${3:-$(sha512sum "$NET/agy.tgz" | cut -d' ' -f1)}" > "$NET/manifest"
}
failed=0
check() { # check <name> <expected> <got>
  if [ "$2" = "$3" ]; then echo "ok   agy $1"; else echo "FAIL agy $1: got '$3', expected '$2'"; failed=$((failed + 1)); fi
}
said='[ "$1" = --version ] && echo VERSION || echo "off=$AGY_CLI_DISABLE_AUTO_UPDATE $*"'
v() { printf '%s' "$said" | sed "s/VERSION/$1/"; }

sh "$A" --version >/dev/null 2>&1; check not-installed 1 $?
release 1.0.0 "$(v 1.0.0)"
check install 1.0.0 "$(sh "$A" --maya-install 2>&1)"
check arguments-and-own-updater-off "off=true -p update me" "$(sh "$A" -p "update me")"
sh "$A" --maya-install >/dev/null 2>&1
check same-version-not-downloaded-again 1 "$(wc -l < "$NET/downloads" | tr -d ' ')"
release 1.1.0 "$(v 1.1.0)" "$(printf '%0128d' 0)"
sh "$A" --maya-install >/dev/null 2>&1; check wrong-hash-refused 1 $?
check wrong-hash-keeps-old 1.0.0 "$(sh "$A" --version)"
release 1.1.0 'exit 1'
sh "$A" --maya-install >/dev/null 2>&1; check broken-version-refused 1 $?
check broken-version-keeps-old 1.0.0 "$(sh "$A" --version)"
release 1.2.0 "$(v 1.2.0)"
check agy-update-goes-through-maya 1.2.0 "$(sh "$A" update 2>&1)"
echo 'exit 9' > "$G/ld-linux-aarch64.so.1"; echo x > "$G/ld-linux-aarch64.so.1.123.old"
check loader-put-back 1.2.0 "$(sh "$A" --version)"
check nothing-left-over "agy glibc loader lock sha512" "$(ls "$MAYA_AGY_DIR" | tr '\n' ' ' | sed 's/ $//')"
check old-loader-gone 7 "$(ls "$G" | wc -l | tr -d ' ')"
[ "$failed" = 0 ]
