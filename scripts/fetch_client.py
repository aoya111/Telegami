#!/usr/bin/env python3
"""Fetch, verify, decompile and audit a Telegram client build.

Usage:
  scripts/fetch_client.py telegram 13.4.2
  scripts/fetch_client.py nekogram 13.4.1

Local layout (matches the existing probe folders):

  ~/workdir/apks/tg/tg_<version>-<code>.apk
  ~/workdir/apks/tg/<version>/sources
  ~/workdir/apks/neko/Nekogram-<version>-<code>-arm64-v8a.apk
  ~/workdir/apks/neko/<version>/mapping.txt
  ~/workdir/apks/neko/<version>/sources

Existing files are reused, so the script is safe to rerun. If a download
fails, fetch the APK yourself and pass --apk; for Nekogram pass --mapping
when the upstream CI artifact has expired.
"""

from __future__ import annotations

import argparse
import glob
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APKS = Path.home() / "workdir" / "apks"

CLIENTS = {
    "telegram": {
        "package": "org.telegram.messenger",
        "dir": "tg",
        "json": "telegram.json",
    },
    "nekogram": {
        "package": "tw.nekomimi.nekogram",
        "dir": "neko",
        "json": "nekogram.json",
    },
}

TELEGRAM_URL = "https://telegram.org/dl/android/apk"
NEKO_REPO = "Nekogram/Nekogram"


class FetchError(RuntimeError):
    pass


def run(cmd: list[str], **kwargs) -> subprocess.CompletedProcess:
    print("+", " ".join(str(part) for part in cmd), file=sys.stderr)
    return subprocess.run([str(part) for part in cmd], **kwargs)


def capture(cmd: list[str]) -> str:
    print("+", " ".join(str(part) for part in cmd), file=sys.stderr)
    result = subprocess.run([str(part) for part in cmd], text=True, capture_output=True)
    if result.returncode != 0:
        raise FetchError(result.stderr.strip() or f"{cmd[0]} exited {result.returncode}")
    return result.stdout


def find_binary(name: str, patterns: list[str]) -> str:
    found = shutil.which(name)
    if found:
        return found
    for pattern in patterns:
        matches = sorted(glob.glob(os.path.expanduser(pattern)))
        if matches:
            return matches[-1]
    raise FetchError(f"{name} not found; add it to PATH")


def apk_name(client: str, version: str, code: int) -> str:
    if client == "telegram":
        return f"tg_{version}-{code}.apk"
    return f"Nekogram-{version}-{code}-arm64-v8a.apk"


def apk_info(apkanalyzer: str, apk: Path) -> dict:
    def field(subcommand: str) -> str:
        output = capture([apkanalyzer, "manifest", subcommand, apk]).strip()
        return output.splitlines()[-1] if output else ""

    return {
        "name": field("version-name"),
        "code": int(field("version-code")),
        "package": field("application-id"),
    }


def find_local_apk(client: str, version: str) -> Path | None:
    folder = APKS / CLIENTS[client]["dir"]
    if client == "telegram":
        pattern = f"tg_{version}-*.apk"
    else:
        pattern = f"Nekogram-{version}-*-arm64-v8a.apk"
    matches = sorted(folder.glob(pattern))
    return matches[0] if matches else None


def download_telegram(version: str, apkanalyzer: str, apk_path: Path | None) -> tuple[Path, dict]:
    folder = APKS / CLIENTS["telegram"]["dir"]
    folder.mkdir(parents=True, exist_ok=True)

    if apk_path:
        apk = apk_path.expanduser()
        if not apk.is_file():
            raise FetchError(f"APK not found: {apk}")
        cleanup = None
    else:
        tmpdir = Path(tempfile.mkdtemp(prefix="telegram-"))
        apk = tmpdir / "Telegram.apk"
        cleanup = tmpdir
        try:
            run(["curl", "-L", "--fail", "--retry", "3", "-o", apk, TELEGRAM_URL], check=True)
        except subprocess.CalledProcessError as exc:
            shutil.rmtree(cleanup, ignore_errors=True)
            raise FetchError(
                "telegram.org download failed; download the APK manually and pass --apk"
            ) from exc

    info = apk_info(apkanalyzer, apk)

    if info["package"] != CLIENTS["telegram"]["package"]:
        raise FetchError(f"{apk.name} is {info['package']}, not Telegram")
    if info["name"] != version:
        raise FetchError(
            f"telegram.org serves {info['name']} ({info['code']}), not {version}. "
            "It only hosts the latest build; download the APK manually and rerun "
            "with --apk (for example from "
            "https://www.apkmirror.com/apk/telegram-fz-llc/telegram/)"
        )

    target = folder / apk_name("telegram", version, info["code"])
    if apk != target and not target.exists():
        if apk_path:
            shutil.copy2(apk, target)
        else:
            shutil.move(str(apk), target)
    if cleanup:
        shutil.rmtree(cleanup, ignore_errors=True)
    return target, info


def download_nekogram(version: str, apkanalyzer: str, apk_path: Path | None) -> tuple[Path, dict]:
    folder = APKS / CLIENTS["nekogram"]["dir"]
    folder.mkdir(parents=True, exist_ok=True)

    if apk_path:
        apk = apk_path.expanduser()
        if not apk.is_file():
            raise FetchError(f"APK not found: {apk}")
    else:
        tmpdir = Path(tempfile.mkdtemp(prefix="nekogram-"))
        try:
            capture(
                [
                    "gh",
                    "release",
                    "download",
                    f"v{version}",
                    "-R",
                    NEKO_REPO,
                    "-p",
                    "*arm64-v8a.apk",
                    "-D",
                    tmpdir,
                ]
            )
            files = list(tmpdir.glob("*.apk"))
            if len(files) != 1:
                raise FetchError(f"expected one APK, got {[f.name for f in files]}")
            apk = files[0]
        except FetchError as exc:
            shutil.rmtree(tmpdir, ignore_errors=True)
            raise FetchError(
                f"Nekogram v{version} download failed; pass --apk with a manual download"
            ) from exc

    info = apk_info(apkanalyzer, apk)
    if info["package"] != CLIENTS["nekogram"]["package"]:
        raise FetchError(f"{apk.name} is {info['package']}, not Nekogram")
    if info["name"] != version:
        raise FetchError(f"download is {info['name']}, not {version}")

    target = folder / (apk.name if not apk_path else apk_name("nekogram", version, info["code"]))
    if apk != target and not target.exists():
        if apk_path:
            shutil.copy2(apk, target)
        else:
            shutil.move(str(apk), target)
    if not apk_path:
        shutil.rmtree(apk.parent, ignore_errors=True)
    return target, info


def fetch_nekogram_mapping(version: str, mapping_path: Path) -> Path:
    if mapping_path.is_file():
        return mapping_path

    runs: list[dict] = []
    try:
        runs = json.loads(
            capture(
                [
                    "gh",
                    "run",
                    "list",
                    "-R",
                    NEKO_REPO,
                    "--branch",
                    f"v{version}",
                    "--limit",
                    "20",
                    "--json",
                    "databaseId,status,conclusion",
                ]
            )
        )
    except (FetchError, json.JSONDecodeError):
        runs = []

    for run_info in runs:
        if run_info.get("status") != "completed" or run_info.get("conclusion") != "success":
            continue
        run_id = run_info["databaseId"]
        artifacts = json.loads(
            capture(["gh", "api", f"repos/{NEKO_REPO}/actions/runs/{run_id}/artifacts"])
        )
        has_outputs = any(
            artifact.get("name") == "outputs" and not artifact.get("expired")
            for artifact in artifacts.get("artifacts", [])
        )
        if not has_outputs:
            continue

        tmpdir = Path(tempfile.mkdtemp(prefix="nekogram-mapping-"))
        try:
            capture(
                [
                    "gh",
                    "run",
                    "download",
                    str(run_id),
                    "-R",
                    NEKO_REPO,
                    "-n",
                    "outputs",
                    "-D",
                    tmpdir,
                ]
            )
            found = list(tmpdir.rglob("mapping/release/mapping.txt"))
            if not found:
                continue
            mapping_path.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(found[0], mapping_path)
            return mapping_path
        finally:
            shutil.rmtree(tmpdir, ignore_errors=True)

    raise FetchError(
        f"no unexpired 'outputs' artifact for Nekogram v{version}; "
        "build that tag locally or pass --mapping"
    )


def decompile(jadx: str, apk: Path, version_dir: Path) -> Path:
    sources = version_dir / "sources"
    if sources.is_dir():
        return sources
    version_dir.mkdir(parents=True, exist_ok=True)
    run([jadx, "-d", version_dir, "--no-res", apk], check=True)
    if not sources.is_dir():
        raise FetchError(f"jadx did not create {sources}")
    return sources


def audit(json_path: Path, sources: Path, report_path: Path) -> int:
    result = subprocess.run(
        [sys.executable, str(ROOT / "scripts" / "audit_obfuscation_mapping.py"), json_path, sources],
        text=True,
        capture_output=True,
    )
    output = (result.stdout or "") + (result.stderr or "")
    report_path.write_text(output)
    return sum(1 for line in output.splitlines() if line.startswith("MISSING "))


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Fetch, decompile and audit a Telegram client build",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=__doc__,
    )
    parser.add_argument("client", choices=sorted(CLIENTS))
    parser.add_argument("version", help="versionName, e.g. 13.4.2")
    parser.add_argument("--apk", type=Path, help="use this APK instead of downloading")
    parser.add_argument("--mapping", type=Path, help="use this R8 mapping.txt (nekogram)")
    args = parser.parse_args()

    if args.mapping and args.client != "nekogram":
        parser.error("--mapping is only used for nekogram")

    try:
        apkanalyzer = find_binary(
            "apkanalyzer", ["~/android-sdk/cmdline-tools/*/bin/apkanalyzer"]
        )
        jadx = find_binary("jadx", ["/nix/store/*-jadx-*/bin/jadx"])

        version_dir = APKS / CLIENTS[args.client]["dir"] / args.version
        apk = args.apk.expanduser() if args.apk else find_local_apk(args.client, args.version)

        if apk:
            info = apk_info(apkanalyzer, apk)
            if info["package"] != CLIENTS[args.client]["package"]:
                raise FetchError(f"{apk.name} is {info['package']}, not {args.client}")
            if info["name"] != args.version:
                raise FetchError(f"{apk.name} is {info['name']}, not {args.version}")
        elif args.client == "telegram":
            apk, info = download_telegram(args.version, apkanalyzer, None)
        else:
            apk, info = download_nekogram(args.version, apkanalyzer, None)

        mapping = None
        if args.client == "nekogram":
            mapping = (
                args.mapping.expanduser()
                if args.mapping
                else fetch_nekogram_mapping(args.version, version_dir / "mapping.txt")
            )

        sources = decompile(jadx, apk, version_dir)
        json_path = ROOT / "app" / "src" / "main" / "assets" / "obfuscation_mappings" / CLIENTS[args.client]["json"]
        report = version_dir / "audit.txt"
        stale = audit(json_path, sources, report)

        print(f"\n{args.client} {info['name']} ({info['code']})")
        print(f"apk:     {apk}")
        print(f"sources: {sources}")
        if mapping:
            print(f"mapping: {mapping}")
        print(f"audit:   {report} ({stale} stale entries)")
        return 0
    except (FetchError, subprocess.CalledProcessError) as exc:
        if isinstance(exc, subprocess.CalledProcessError):
            print(f"error: command failed: {' '.join(map(str, exc.cmd))}", file=sys.stderr)
        else:
            print(f"error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
