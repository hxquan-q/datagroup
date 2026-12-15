#!/usr/bin/env bash
# Build the XIAOAI Windows Server one-click deployment package.
# Requires bash, curl, unzip, zip, sha256sum and python3. The standalone JAR needs
# Maven + pnpm with the frontend/docs dependencies installed, or pass --skip-jar
# together with --jar <path>.
#
# Usage:
#   deploy/windows/build-package.sh [version] [options]
# Options:
#   --skip-jar        Use the existing backend/app/target/dati-app-<version>.jar
#   --jar <path>      Use a specific standalone JAR
#   --out <dir>       Output directory (default: dist/windows)
#   --cache <dir>     Dependency download cache (default: dist/.windows-deps-cache)
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$DIR/../.." && pwd)"
source "$DIR/deps.env"

VERSION=""
SKIP_JAR=0
JAR_INPUT=""
OUT_DIR="$ROOT/dist/windows"
CACHE_DIR="$ROOT/dist/.windows-deps-cache"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --skip-jar) SKIP_JAR=1; shift ;;
    --jar) JAR_INPUT=${2:?--jar needs a path}; shift 2 ;;
    --out) OUT_DIR=${2:?--out needs a directory}; shift 2 ;;
    --cache) CACHE_DIR=${2:?--cache needs a directory}; shift 2 ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    -*) echo "未知参数：$1" >&2; exit 1 ;;
    *) if [[ -n "$VERSION" ]]; then echo "重复的版本参数：$1" >&2; exit 1; fi; VERSION="$1"; shift ;;
  esac
done

if [[ -z "$VERSION" ]]; then
  VERSION="$(python3 - "$ROOT/pom.xml" <<'PY'
import sys, xml.etree.ElementTree as ET
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
print(ET.parse(sys.argv[1]).getroot().findtext("m:version", namespaces=ns))
PY
)"
fi
pom_version="$(python3 - "$ROOT/pom.xml" <<'PY'
import sys, xml.etree.ElementTree as ET
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
print(ET.parse(sys.argv[1]).getroot().findtext("m:version", namespaces=ns))
PY
)"
if [[ "$VERSION" != "$pom_version" ]]; then
  echo "版本 $VERSION 与 pom.xml 中的 $pom_version 不一致" >&2
  exit 1
fi

for required in JRE_VERSION JRE_URL JRE_ARCHIVE JRE_SHA256 POSTGRES_VERSION POSTGRES_URL POSTGRES_ARCHIVE POSTGRES_SHA256 NSSM_VERSION NSSM_URL NSSM_SHA256; do
  if [[ -z "${!required:-}" ]]; then
    echo "deps.env 缺少变量 $required" >&2
    exit 1
  fi
done

for tool in curl unzip zip sha256sum python3; do
  command -v "$tool" >/dev/null 2>&1 || { echo "缺少打包工具：$tool" >&2; exit 1; }
done

# ---- standalone JAR ----
if [[ -n "$JAR_INPUT" ]]; then
  JAR_PATH="$JAR_INPUT"
  if [[ "$JAR_PATH" != /* ]]; then JAR_PATH="$(pwd)/$JAR_PATH"; fi
else
  JAR_PATH="$ROOT/backend/app/target/dati-app-$VERSION.jar"
fi

if [[ "$SKIP_JAR" -eq 0 && -z "$JAR_INPUT" ]]; then
  if [[ ! -d "$ROOT/frontend/node_modules" ]]; then
    echo "缺少 frontend/node_modules，请先在 frontend 目录执行 pnpm install --frozen-lockfile" >&2
    exit 1
  fi
  echo "构建 standalone JAR（包含前端与使用文档）..."
  (cd "$ROOT" && mvn -B -DskipTests -Pstandalone package -pl app -am -f backend/pom.xml)
fi
if [[ ! -f "$JAR_PATH" ]]; then
  echo "未找到 standalone JAR：$JAR_PATH" >&2
  exit 1
fi

mkdir -p "$CACHE_DIR" "$OUT_DIR"
CACHE_DIR="$(cd "$CACHE_DIR" && pwd)"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"

sha256_of() { sha256sum "$1" | awk '{print $1}'; }

ensure_dep() {
  local name="$1" url="$2" expected="$3"
  local dest="$CACHE_DIR/$name"
  if [[ -f "$dest" ]]; then
    local current
    current="$(sha256_of "$dest")"
    if [[ "$current" == "$expected" ]]; then
      echo "使用已缓存依赖：$name"
      return
    fi
    echo "缓存校验未通过，重新下载：$name" >&2
    rm -f "$dest"
  fi
  echo "下载依赖：$name"
  curl -fsSL --retry 3 --retry-delay 3 -A 'Mozilla/5.0 XIAOAI-Packager/1.0' -o "$dest.part" "$url"
  local actual
  actual="$(sha256_of "$dest.part")"
  if [[ "$actual" != "$expected" ]]; then
    rm -f "$dest.part"
    echo "SHA256 校验失败：$name（期望 $expected，实际 $actual）" >&2
    exit 1
  fi
  mv "$dest.part" "$dest"
}

ensure_dep "$JRE_ARCHIVE" "$JRE_URL" "$JRE_SHA256"
ensure_dep "$POSTGRES_ARCHIVE" "$POSTGRES_URL" "$POSTGRES_SHA256"

NSSM_VENDOR="$DIR/vendor/nssm-$NSSM_VERSION.zip"
if [[ -f "$NSSM_VENDOR" ]]; then
  if [[ "$(sha256_of "$NSSM_VENDOR")" != "$NSSM_SHA256" ]]; then
    echo "vendor/nssm-$NSSM_VERSION.zip 的 SHA256 与 deps.env 不一致" >&2
    exit 1
  fi
  cp -f "$NSSM_VENDOR" "$CACHE_DIR/nssm-$NSSM_VERSION.zip"
fi
ensure_dep "nssm-$NSSM_VERSION.zip" "$NSSM_URL" "$NSSM_SHA256"

STAGE_PARENT="$OUT_DIR/.stage"
STAGE_NAME="xiaoai-windows-server-$VERSION"
STAGE="$STAGE_PARENT/$STAGE_NAME"
rm -rf "$STAGE_PARENT"
mkdir -p "$STAGE/app" "$STAGE/deps" "$STAGE/scripts" "$STAGE/tools"

cp "$JAR_PATH" "$STAGE/app/dati-app-$VERSION.jar"
cp "$CACHE_DIR/$JRE_ARCHIVE" "$STAGE/deps/"
cp "$CACHE_DIR/$POSTGRES_ARCHIVE" "$STAGE/deps/"
cp "$DIR/installer/deploy.cmd" "$STAGE/deploy.cmd"
cp "$DIR/installer/README.txt" "$STAGE/README.txt"
cp "$DIR/installer/scripts/"*.ps1 "$STAGE/scripts/"
cp "$DIR/installer/scripts/manage.cmd" "$STAGE/scripts/manage.cmd"
cp "$DIR/installer/scripts/start.cmd" "$STAGE/scripts/start.cmd"

unzip -p "$CACHE_DIR/nssm-$NSSM_VERSION.zip" "nssm-$NSSM_VERSION/win64/nssm.exe" > "$STAGE/tools/nssm.exe"
unzip -p "$CACHE_DIR/nssm-$NSSM_VERSION.zip" "nssm-$NSSM_VERSION/README.txt" > "$STAGE/tools/NSSM-README.txt"
unzip -p "$CACHE_DIR/nssm-$NSSM_VERSION.zip" "nssm-$NSSM_VERSION/ChangeLog.txt" > "$STAGE/tools/NSSM-ChangeLog.txt"

COMMIT="$(git -C "$ROOT" rev-parse HEAD 2>/dev/null || echo unknown)"
DIRTY="false"
if [[ -n "$(git -C "$ROOT" status --porcelain 2>/dev/null || true)" ]]; then DIRTY="true"; fi
BUILT_AT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

python3 - "$STAGE" "$VERSION" "$COMMIT" "$DIRTY" "$BUILT_AT" \
  "$JRE_VERSION" "$JRE_ARCHIVE" "$POSTGRES_VERSION" "$POSTGRES_ARCHIVE" "$NSSM_VERSION" <<'PY'
import json, pathlib, sys
stage = pathlib.Path(sys.argv[1])
version, commit, dirty, built_at, jre_version, jre_archive, pg_version, pg_archive, nssm_version = sys.argv[2:11]
manifest = {
    "product": "XIAOAI",
    "version": version,
    "commit": commit,
    "dirty": dirty == "true",
    "builtAt": built_at,
    "appJar": f"dati-app-{version}.jar",
    "jre": {"version": jre_version, "archive": f"deps/{jre_archive}"},
    "postgresql": {"version": pg_version, "archive": f"deps/{pg_archive}"},
    "nssmVersion": nssm_version,
}
(stage / "package-manifest.json").write_text(
    json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

# Normalize Windows text files: PowerShell 5.1 needs UTF-8 BOM on .ps1 scripts,
# Notepad reads UTF-8 BOM .txt cleanly, and .cmd files stay ASCII with CRLF.
for p in stage.rglob("*.ps1"):
    text = p.read_text(encoding="utf-8-sig").replace("\r\n", "\n").replace("\r", "\n")
    p.write_bytes(b"\xef\xbb\xbf" + text.replace("\n", "\r\n").encode("utf-8"))
for p in stage.rglob("*.cmd"):
    text = p.read_text(encoding="utf-8-sig").replace("\r\n", "\n").replace("\r", "\n")
    p.write_bytes(text.replace("\n", "\r\n").encode("ascii"))
readme = stage / "README.txt"
text = readme.read_text(encoding="utf-8-sig").replace("\r\n", "\n").replace("\r", "\n")
readme.write_bytes(b"\xef\xbb\xbf" + text.replace("\n", "\r\n").encode("utf-8"))
PY

OUT_ZIP="$OUT_DIR/xiaoai-windows-server-$VERSION.zip"
TMP_ZIP="$OUT_ZIP.tmp"
rm -f "$TMP_ZIP"
(cd "$STAGE_PARENT" && zip -q -r -9 "$TMP_ZIP" "$STAGE_NAME")
mv "$TMP_ZIP" "$OUT_ZIP"
(cd "$OUT_DIR" && sha256sum "xiaoai-windows-server-$VERSION.zip" > "xiaoai-windows-server-$VERSION.zip.sha256")
rm -rf "$STAGE_PARENT"

echo "部署包已生成：$OUT_ZIP"
echo "大小：$(du -h "$OUT_ZIP" | cut -f1)"
echo "校验文件：$OUT_ZIP.sha256"
