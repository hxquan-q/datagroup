#!/usr/bin/env bash
# Build the standalone release JAR (frontend + user guide bundled) and write a
# release manifest binding the artifact to its version, tag and commit.
# Usage: scripts/build-release.sh <version> [output-dir]
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$DIR/.." && pwd)"
version=${1:?Usage: scripts/build-release.sh <version> [output-dir]}
out_dir=${2:-"$ROOT/dist"}

cd "$ROOT"

pom_version=$(python3 - <<'PY'
import xml.etree.ElementTree as ET
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
print(ET.parse("pom.xml").getroot().findtext("m:version", namespaces=ns))
PY
)
if [[ $pom_version != "$version" ]]; then
  echo "error: requested version $version does not match project version $pom_version in pom.xml" >&2
  exit 1
fi

git fetch --tags --quiet || true
commit=$(git rev-parse HEAD)
dirty=false
if [[ -n $(git status --porcelain --untracked-files=no) ]]; then
  dirty=true
fi

tag="v$version"
if git rev-parse -q --verify "refs/tags/$tag" >/dev/null; then
  tag_commit=$(git rev-list -n 1 "$tag")
  if [[ $tag_commit != "$commit" ]]; then
    echo "warning: tag $tag points at $tag_commit, not HEAD $commit" >&2
  fi
else
  echo "warning: tag $tag does not exist yet; manifest records the intended tag." >&2
fi

mvn -B -DskipTests -Pstandalone package -pl app -am -f backend/pom.xml

jar=$(ls -t backend/app/target/dati-app-*.jar | grep -v '\.original' | head -1)
[[ -f $jar ]] || { echo "release jar not found" >&2; exit 1; }

mkdir -p "$out_dir"
artifact="$out_dir/dati-app-$version.jar"
cp "$jar" "$artifact"

python3 - "$artifact" "$version" "$tag" "$commit" "$dirty" <<'PY'
import hashlib, json, sys, datetime
artifact, version, tag, commit, dirty = sys.argv[1:6]
h = hashlib.sha256()
with open(artifact, "rb") as f:
    for chunk in iter(lambda: f.read(1 << 20), b""):
        h.update(chunk)
manifest = {
    "product": "XIAOAI (datagroup)",
    "version": version,
    "tag": tag,
    "commit": commit,
    "dirty_worktree": dirty == "true",
    "built_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
    "artifact": artifact.rsplit("/", 1)[-1],
    "sha256": h.hexdigest(),
    "java": "21",
    "profile": "prod",
}
path = artifact + ".manifest.json"
with open(path, "w") as f:
    json.dump(manifest, f, indent=2, ensure_ascii=False)
    f.write("\n")
print(path)
PY

echo "Release artifact: $artifact"
