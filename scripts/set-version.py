#!/usr/bin/env python3
"""Check or update XIAOAI release versions without reformatting source files."""

import argparse
import json
import re
import shutil
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent.parent
PLATFORM = "backend/core/src/main/java/com/dati/base/PlatformVersion.java"
MAVEN = "{http://maven.apache.org/POM/4.0.0}"


def check_version(source, actual, expected=None):
    if not isinstance(actual, str) or not re.fullmatch(r"[0-9A-Za-z][0-9A-Za-z.+_-]*", actual):
        raise ValueError(f"{source}: missing or invalid version {actual!r}")
    if expected is not None and actual != expected:
        raise ValueError(f"{source}: expected {expected!r}, found {actual!r}")


def read_pom(path):
    content = path.read_bytes().decode("utf-8")
    try:
        return content, ET.fromstring(content)
    except ET.ParseError as error:
        raise ValueError(f"{path}: {error}") from error


def collect_poms(path, current, target, changes):
    path = path.resolve()
    relative = path.relative_to(ROOT_DIR)
    if path in changes:
        raise ValueError(f"{relative}: repeated Maven module")
    content, project = read_pom(path)
    fields = [project]
    if relative != Path("pom.xml"):
        parent = project.find(MAVEN + "parent")
        if parent is None or parent.findtext(MAVEN + "groupId") != "com.dati":
            raise ValueError(f"{relative}: missing com.dati parent")
        fields = [parent]
        if project.find(MAVEN + "version") is not None:
            fields.append(project)

    for owner in fields:
        field = "parent.version" if owner is not project else "version"
        version = owner.findtext(MAVEN + "version")
        check_version(f"{relative} {field}", version, current)
        if current != target:
            artifact = owner.findtext(MAVEN + "artifactId")
            if not artifact:
                raise ValueError(f"{relative}: missing artifactId")
            pattern = rf"(<artifactId>{re.escape(artifact)}</artifactId>\s*<version>){re.escape(current)}</version>"
            content = re.sub(pattern, rf"\g<1>{target}</version>", content, count=1)
            owner.find(MAVEN + "version").text = target

    # Only the selected version elements may change, including in parent POMs.
    if current != target and ET.tostring(ET.fromstring(content)) != ET.tostring(project):
        raise ValueError(f"{relative}: cannot safely update Maven version")
    changes[path] = content
    modules = project.findall(f"{MAVEN}modules/{MAVEN}module")
    if project.findtext(MAVEN + "packaging") == "pom" and not modules:
        raise ValueError(f"{relative}: missing Maven modules")
    for module in modules:
        if not (module.text or "").strip():
            raise ValueError(f"{relative}: empty Maven module")
        child = path.parent / module.text.strip()
        collect_poms(child if child.is_file() else child / "pom.xml", current, target, changes)


def collect_json(relative, current, target, changes, openapi=False):
    path = ROOT_DIR / relative
    content = path.read_bytes().decode("utf-8")
    try:
        data = json.loads(content)
    except json.JSONDecodeError as error:
        raise ValueError(f"{relative}: {error}") from error
    if not isinstance(data, dict):
        raise ValueError(f"{relative}: expected a JSON object")
    owner = data.get("info") if openapi else data
    version = owner.get("version") if isinstance(owner, dict) else None
    field = "info.version" if openapi else "version"
    check_version(f"{relative} {field}", version, current)
    if current != target:
        owner["version"] = target
        pattern = rf'("version"\s*:\s*"){re.escape(current)}"'
        content = re.sub(pattern, rf'\g<1>{target}"', content, count=1)
        if json.loads(content) != data:
            raise ValueError(f"{relative}: cannot safely update {field}")
        changes[path] = content


def collect_text(relative, pattern, current, target, changes):
    path = ROOT_DIR / relative
    content = path.read_bytes().decode("utf-8")
    matches = list(re.finditer(pattern, content, re.MULTILINE))
    if len(matches) != 1:
        raise ValueError(f"{relative}: expected one version declaration, found {len(matches)}")
    match = matches[0]
    check_version(relative, match[1], current)
    changes[path] = content[:match.start(1)] + target + content[match.end(1):]


def write_changes(changes):
    # Stage all replacements and backups on the same filesystem before switching files.
    with tempfile.TemporaryDirectory(dir=ROOT_DIR) as directory:
        staged = []
        for index, (path, content) in enumerate(changes.items()):
            backup = Path(directory) / f"{index}.old"
            replacement = Path(directory) / f"{index}.new"
            shutil.copy2(path, backup)
            replacement.write_bytes(content.encode("utf-8"))
            shutil.copymode(path, replacement)
            staged.append((path, replacement, backup))
        replaced = []
        try:
            for path, replacement, backup in staged:
                replacement.replace(path)
                replaced.append((path, backup))
        except BaseException:
            for path, backup in reversed(replaced):
                backup.replace(path)
            raise


def check_jar(path, expected):
    properties = "META-INF/maven/com.dati/dati-app/pom.properties"
    manifest = "META-INF/MANIFEST.MF"
    with zipfile.ZipFile(path) as jar:
        names = set(jar.namelist())
        versions = {}
        if properties in names:
            text = jar.read(properties).decode("utf-8")
            match = re.search(r"(?m)^version[ \t]*=[ \t]*(\S+)", text)
            versions[properties] = match[1] if match else None
        if manifest not in names:
            raise ValueError(f"{path}: missing {manifest}")
        text = jar.read(manifest).decode("utf-8").replace("\r\n", "\n")
        main_section = text.partition("\n\n")[0].replace("\n ", "")
        headers = dict(line.split(": ", 1) for line in main_section.splitlines() if ": " in line)
        for header, prefix in (("Main-Class", ""), ("Start-Class", "BOOT-INF/classes/")):
            class_name = headers.get(header, "").replace(".", "/")
            if not class_name or f"{prefix}{class_name}.class" not in names:
                raise ValueError(f"{path}: missing or invalid {header}")
        if "Implementation-Version" in headers:
            versions[manifest] = headers["Implementation-Version"]
        if not versions:
            raise ValueError(f"{path}: missing application version metadata")
        for source, version in versions.items():
            check_version(f"{path} {source}", version, expected)
        for entry in ("index.html", "docs/index.html"):
            name = "BOOT-INF/classes/static/" + entry
            if name not in names or not jar.read(name).strip():
                raise ValueError(f"{path}: missing or empty {name}")
    print(f"Verified standalone JAR {path} ({expected})")


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true", help="Check against the root POM or an expected version")
    mode.add_argument("--check-jar", type=Path, metavar="JAR", help="Check a standalone JAR against VERSION")
    parser.add_argument("version", nargs="?", metavar="VERSION")
    args = parser.parse_args()
    if not args.check and args.version is None:
        parser.error("VERSION is required")
    if args.check_jar:
        check_jar(args.check_jar, args.version)
        return

    root = ROOT_DIR / "pom.xml"
    current = read_pom(root)[1].findtext(MAVEN + "version")
    check_version("pom.xml", current, args.version if args.check else None)
    target = current if args.check else args.version.strip()
    check_version("requested version", target)

    changes = {}
    collect_poms(root, current, target, changes)
    collect_text(PLATFORM, r'^[ \t]*public static final String CURRENT\s*=\s*"([^"]*)"\s*;', current, target, changes)
    collect_text("Dockerfile", r"^ARG PROJECT_VERSION=([^\s]+)", current, target, changes)
    collect_json("frontend/package.json", current, target, changes)
    for relative in ("docs/api/openapi.json", "skills/dati-ops/openapi.json"):
        collect_json(relative, current, target, changes, openapi=True)

    if current == target:
        print(f"Project versions match {current}. No changes made.")
        return
    write_changes(changes)
    print(f"Updated XIAOAI version: {current} -> {target}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, zipfile.BadZipFile) as error:
        sys.exit(f"error: {error}")
