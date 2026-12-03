# Copyright (c) 2026, Glavo. All rights reserved.
# DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
#
# This code is free software; you can redistribute it and/or modify it
# under the terms of the GNU General Public License version 2 only, as
# published by the Free Software Foundation.
#
# This code is distributed in the hope that it will be useful, but WITHOUT
# ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
# FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
# version 2 for more details (a copy is included in the LICENSE file that
# accompanied this code).
#
# You should have received a copy of the GNU General Public License version
# 2 along with this work; if not, write to the Free Software Foundation,
# Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.

"""Audit a full Windows JDK image against Windows XP system exports."""

import argparse
import json
import shutil
import struct
import subprocess
import sys
from collections import Counter, defaultdict
from dataclasses import dataclass
from hashlib import sha256
from io import BytesIO
from pathlib import Path, PurePosixPath
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile

from pe import PE


ARCHIVES = {".jar", ".zip", ".jmod", ".sym"}
NATIVES = {".dll", ".exe"}
TARGETS = {"x86": (0x14c, (5, 1), "5.1.2600"), "x64": (0x8664, (5, 2), "5.2.3790")}


def redistributable(name):
    return name.startswith(("api-ms-win-", "vcruntime", "msvcp1", "msvcr1",
                            "concrt", "vccorlib", "ucrtbase"))


def split_forwarder(value):
    lib, symbol = value.rsplit(".", 1)
    lib = lib.lower()
    if "." not in lib:
        lib += ".dll"
    return lib, symbol


class SystemExports:
    def __init__(self, arch, catalog, system_dir):
        self.machine, _, version = TARGETS[arch]
        self.catalog = catalog / arch / (version + ".txt")
        self.exports = {}
        table = None
        for index, line in enumerate(self.catalog.read_text("utf-8-sig").splitlines(), 1):
            if not line:
                continue
            if line.startswith("[") and line.endswith("]"):
                table = self.exports.setdefault(line[1:-1].lower(), {})
                continue
            ordinal, _, name = line.partition("=")
            if table is None or not ordinal.isdecimal():
                raise ValueError(f"{self.catalog}:{index}: invalid export entry {line!r}")
            table[f"#{int(ordinal)}"] = None
            if name:
                table[name] = None

        self.system_files = {}
        if system_dir is not None:
            self.system_files = {p.name.lower(): p for p in system_dir.iterdir() if p.is_file()}
        self.used_files = set()

    def get(self, name):
        # An optional directory may contain thousands of unrelated system binaries.
        if name in self.system_files and name not in self.used_files and name in self.exports:
            path = self.system_files[name]
            try:
                pe = PE(path.read_bytes())
                if pe.machine != self.machine:
                    raise ValueError(f"unexpected machine type {pe.machine:#x}")
                self.exports[name] = pe.exports()
            except (ValueError, struct.error) as exc:
                raise ValueError(f"{path}: invalid system binary: {exc}") from exc
            self.used_files.add(name)
        return self.exports.get(name)


@dataclass
class Binary:
    name: str
    digest: str
    pe: PE
    imports: dict
    exports: dict
    locations: list


class Inventory:
    def __init__(self):
        self.binaries = {}
        self.installed = {}
        self.embedded = set()
        self.jmod_installed = {}
        self.jmod_resources = {}
        self.jimage_resources = {}
        self.archive_counts = Counter()
        self.blobs = set()
        self.errors = []

    def add(self, location, name, data, *, embedded=False):
        digest = sha256(data).hexdigest()
        name = PurePosixPath(name).name.lower()
        key = (name, digest)
        if embedded:
            self.embedded.add(key)
        if key not in self.binaries:
            try:
                pe = PE(data)
                imports = {"ordinary": list(pe.imports()), "delay": list(pe.imports(delay=True))}
                exports = pe.exports()
            except (ValueError, struct.error) as exc:
                raise ValueError(f"{location}: invalid PE: {exc}") from exc
            self.binaries[key] = Binary(name, digest, pe, imports, exports, [])
        locations = self.binaries[key].locations
        if location in locations:
            self.errors.append("Duplicate PE path: " + location)
        locations.append(location)
        return digest

    def collect_archive(self, label, source):
        kind = PurePosixPath(label).suffix.lower()
        self.archive_counts[kind] += 1
        try:
            with ZipFile(source) as archive:
                for item in archive.infolist():
                    name = item.filename
                    suffix = PurePosixPath(name).suffix.lower()
                    location = label + "!/" + name
                    if suffix in ARCHIVES:
                        self.collect_archive(location, BytesIO(archive.read(item)))
                    elif suffix in NATIVES:
                        installed = kind == ".jmod" and name.startswith(("bin/", "lib/"))
                        digest = self.add(location, name, archive.read(item), embedded=not installed)
                        if kind == ".jmod":
                            self.add_jmod_entry(label, name, digest)
        except BadZipFile as exc:
            raise ValueError(f"{label}: invalid archive: {exc}") from exc

    def add_jmod_entry(self, label, name, digest):
        section, _, path = name.partition("/")
        if section == "classes":
            module = PurePosixPath(label).stem
            self.jmod_resources[f"{module}/{path}"] = digest
        elif section in ("bin", "lib"):
            # jlink installs both native libraries and launchers under bin on Windows.
            target = "bin/" + path
            if target in self.jmod_installed and self.jmod_installed[target] != digest:
                self.errors.append("Conflicting JMOD binaries: " + target)
            self.jmod_installed[target] = digest
        else:
            self.errors.append(f"Unexpected JMOD PE section: {label}!/{name}")

    def compare(self, expected, actual, kind):
        for path in sorted(expected.keys() | actual.keys()):
            if expected.get(path) != actual.get(path):
                self.errors.append(f"{kind} differ: {path}")

    def collect(self, root, jimage):
        modules = root / "lib/modules"
        if not modules.is_file() or not (root / "jmods").is_dir():
            raise ValueError(f"{root}: expected a full JDK image with lib/modules and jmods")
        self.blobs.add("lib/modules")
        for path in sorted(root.rglob("*")):
            if not path.is_file():
                continue
            rel = path.relative_to(root).as_posix()
            suffix = path.suffix.lower()
            if suffix in NATIVES:
                self.installed[rel] = self.add(rel, rel, path.read_bytes())
            elif suffix in ARCHIVES:
                self.collect_archive(rel, path)
            else:
                continue
            self.blobs.add(rel)

        with TemporaryDirectory() as tmp:
            cmd = [jimage, "-J-XX:ActiveProcessorCount=1", "-J-Xmx96m", "extract", "--include",
                   r"regex:(?i:.*\.(exe|dll|jar|zip|jmod|sym))", "--dir", tmp, str(modules)]
            result = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            if result.returncode:
                detail = result.stdout.decode(errors="replace").strip()
                raise ValueError(f"{jimage} could not read {modules} (exit {result.returncode}): {detail}")
            for file in sorted(Path(tmp).rglob("*")):
                if file.is_file():
                    name = file.relative_to(tmp).as_posix()
                    location = "lib/modules!/" + name
                    if file.suffix.lower() in ARCHIVES:
                        self.collect_archive(location, file)
                    else:
                        self.jimage_resources[name] = self.add(location, name, file.read_bytes(), embedded=True)

        self.compare(self.jmod_resources, self.jimage_resources, "JMOD and jimage resources")
        self.compare(self.jmod_installed, self.installed, "JMOD and installed binaries")
        if not self.installed or not self.jmod_installed:
            self.errors.append("No installed or JMOD native binaries found")

    def check_zip(self, root, path):
        checked = set()
        try:
            with ZipFile(path) as archive:
                corrupt = archive.testzip()
                if corrupt:
                    self.errors.append(f"{path.name}: CRC error: {corrupt}")
                roots = [name[:-len("lib/modules")] for name in archive.namelist()
                         if name == "lib/modules" or name.endswith("/lib/modules")]
                if len(roots) != 1:
                    raise ValueError(f"{path}: expected one JDK root containing lib/modules, found {len(roots)}")
                prefix = roots[0]
                for item in archive.infolist():
                    if item.is_dir():
                        continue
                    if not item.filename.startswith(prefix):
                        self.errors.append("Unexpected ZIP entry outside JDK root: " + item.filename)
                        continue
                    rel = item.filename[len(prefix):]
                    if rel != "lib/modules" and PurePosixPath(rel).suffix.lower() not in NATIVES | ARCHIVES:
                        continue
                    if rel in checked:
                        self.errors.append("Duplicate ZIP entry: " + rel)
                    checked.add(rel)
                    if rel not in self.blobs:
                        continue
                    local = root / rel
                    with archive.open(item) as archived, local.open("rb") as installed:
                        while True:
                            block = archived.read(1024 * 1024)
                            if block != installed.read(1024 * 1024):
                                self.errors.append("ZIP data differs: " + rel)
                                break
                            if not block:
                                break
        except BadZipFile as exc:
            raise ValueError(f"{path}: invalid archive: {exc}") from exc
        for name in sorted(self.blobs ^ checked):
            self.errors.append("ZIP membership differs: " + name)
        return len(checked)


class ImportResolver:
    def __init__(self, inventory, system):
        self.bundled = {}
        self.embedded = inventory.embedded
        installed = {(PurePosixPath(path).name.lower(), digest) for path, digest in inventory.installed.items()}
        self.resource_only = {name for name, digest in self.embedded - installed}
        self.system = system
        self.system_imports = defaultdict(set)
        self.forwarders = set()
        for key in sorted(installed):
            binary = inventory.binaries[key]
            if not binary.name.endswith(".dll"):
                continue
            if binary.name in self.bundled:
                inventory.errors.append("Conflicting installed DLLs: " + binary.name)
            self.bundled[binary.name] = binary.exports

    def resolve(self, dll, symbol, *, embedded):
        seen = []
        while True:
            ref = dll + "!" + symbol
            if ref in seen:
                return "Forwarder loop: " + " -> ".join(seen + [ref])
            seen.append(ref)
            if dll in self.bundled:
                if embedded:
                    return "Verify installed DLL visibility from extracted resource: " + " -> ".join(seen)
                exports = self.bundled[dll]
            else:
                if embedded and dll in self.resource_only:
                    return "Verify DLL visibility among extracted resources: " + " -> ".join(seen)
                exports = self.system.get(dll)
                if exports is None and dll in self.resource_only:
                    return "DLL exists only in an archive; verify extraction and search path: " + " -> ".join(seen)
                self.system_imports[dll].add(symbol)
            if exports is None:
                return "Missing DLL: " + " -> ".join(seen)
            if symbol not in exports:
                return "Missing export: " + " -> ".join(seen)
            forward = exports[symbol]
            if forward is None:
                return None
            self.forwarders.add((ref, forward))
            dll, symbol = split_forwarder(forward)


def check_binary(binary, resolver, arch):
    machine, version, _ = TARGETS[arch]
    pe = binary.pe
    embedded = (binary.name, binary.digest) in resolver.embedded
    errors = set()
    if pe.machine != machine or pe.pe32 != (arch == "x86"):
        errors.add("Wrong target architecture")
    if pe.subsystem not in (2, 3) or pe.subsystem_version > version:
        errors.add("Incompatible PE subsystem")
    if pe.os_version > version:
        errors.add("PE operating system version exceeds target")
    if redistributable(binary.name):
        errors.add("Bundled MSVC/UCRT redistributable")

    imports = {}
    ordinal_count = 0
    for kind, entries in binary.imports.items():
        imported = defaultdict(list)
        for dll, symbol in entries:
            imported[dll].append(symbol)
            ordinal_count += symbol.startswith("#")
            error = resolver.resolve(dll, symbol, embedded=embedded)
            if error:
                errors.add(kind + " " + error)
            if redistributable(dll):
                errors.add(kind + " imports modern CRT/API set: " + dll)
        imports[kind] = {dll: sorted(symbols) for dll, symbols in sorted(imported.items())}

    for forward in set(binary.exports.values()) - {None}:
        dll, symbol = split_forwarder(forward)
        error = resolver.resolve(dll, symbol, embedded=embedded)
        if error:
            errors.add("forwarded " + error)
        if redistributable(dll):
            errors.add("forwards to modern CRT/API set: " + dll)

    return {
        "name": binary.name, "size": len(pe.data), "sha256": binary.digest,
        "machine": f"0x{pe.machine:04x}", "pe32": pe.pe32,
        "subsystem": pe.subsystem, "subsystem_version": "%d.%02d" % pe.subsystem_version,
        "os_version": "%d.%02d" % pe.os_version, "locations": binary.locations,
        "imports": imports, "ordinary_count": len(binary.imports["ordinary"]),
        "delay_count": len(binary.imports["delay"]), "ordinal_count": ordinal_count,
        "problems": sorted(errors),
    }


def compare_baseline(path, arch, rows, errors):
    try:
        expected = json.loads(path.read_text(encoding="utf-8"))
        if expected["architecture"] != arch:
            raise ValueError(f"expected {arch} baseline")
        by_name = {row["name"]: row for row in rows}
        for original in expected["binaries"]:
            name = original["name"]
            if redistributable(name):
                continue
            if name not in by_name:
                errors.append("Missing previously shipped binary: " + name)
            elif name.endswith(".exe") and by_name[name]["subsystem"] != original["subsystem"]:
                errors.append("Executable console/GUI subsystem changed: " + name)
    except (KeyError, TypeError, ValueError) as exc:
        raise ValueError(f"{path}: invalid baseline: {exc}") from exc


def audit(args):
    root = args.image.resolve()
    system = SystemExports(args.arch, args.catalog, args.system_dir)
    inventory = Inventory()
    inventory.collect(root, args.jimage)
    zip_count = inventory.check_zip(root, args.zip) if args.zip else 0
    resolver = ImportResolver(inventory, system)
    rows = []
    for binary in sorted(inventory.binaries.values(), key=lambda item: item.name):
        try:
            rows.append(check_binary(binary, resolver, args.arch))
        except ValueError as exc:
            raise ValueError(f"{binary.locations[0]}: {exc}") from exc
    if args.expect:
        compare_baseline(args.expect, args.arch, rows, inventory.errors)

    summary = {
        "installed_pe": len(inventory.installed),
        "jmod_pe": len(inventory.jmod_installed) + len(inventory.jmod_resources),
        "jimage_pe": len(inventory.jimage_resources), "unique_binaries": len(rows),
        "incompatible_binaries": sum(bool(row["problems"]) for row in rows),
        "bundled_redist": sum(redistributable(row["name"]) for row in rows),
        "total_pe_occurrences": sum(len(row["locations"]) for row in rows),
        "import_counts": {kind: sum(row[kind + "_count"] for row in rows)
                          for kind in ("ordinary", "delay", "ordinal")},
        "resolved_forwarder_edges": len(resolver.forwarders),
        "container_problems": len(inventory.errors),
        "zip_native_and_container_blobs_verified": zip_count,
    }
    report = {
        "architecture": args.arch, "image": root.name, "archive": args.zip.name if args.zip else None,
        "export_catalog": f"{args.arch}/{system.catalog.name}",
        "export_catalog_sha256": sha256(system.catalog.read_bytes()).hexdigest(),
        "actual_system_exports": sorted(system.used_files),
        "system_imports": {dll: sorted(names) for dll, names in sorted(resolver.system_imports.items())},
        "resolved_forwarders": sorted(resolver.forwarders), "archives_scanned": inventory.archive_counts,
        "summary": summary, "container_errors": inventory.errors, "binaries": rows,
    }
    args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"{args.arch}: {len(rows)} binaries, {summary['incompatible_binaries']} incompatible, "
          f"{len(inventory.errors)} packaging errors; details in {args.report}")
    return int(bool(summary["incompatible_binaries"] or inventory.errors))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("arch", choices=TARGETS)
    parser.add_argument("--image", type=Path, required=True, help="full JDK image directory")
    parser.add_argument("--catalog", type=Path, required=True, help="Config directory from YY-Thunks")
    parser.add_argument("--system-dir", type=Path, help="same-architecture XP system files for forwarder validation")
    parser.add_argument("--jimage", default=shutil.which("jimage"), help="host JDK jimage tool (default: PATH)")
    parser.add_argument("--expect", type=Path, help="previous audit report to check binary coverage and GUI/console types")
    parser.add_argument("--zip", type=Path, help="release ZIP to check against the image")
    parser.add_argument("--report", type=Path, required=True, help="output JSON report")
    args = parser.parse_args()
    if not args.jimage:
        parser.error("pass --jimage or place the host JDK jimage tool on PATH")
    try:
        return audit(args)
    except (OSError, ValueError) as exc:
        print(f"Audit failed: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
