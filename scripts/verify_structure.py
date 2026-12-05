#!/usr/bin/env python3
"""Verify mapping members against JADX sources using structure.

Names change between client builds, but some things do not: the field passed
next to the "chat_id" key, the field assigned from "my_profile", the only
field of type TLRPC.Message, or a method's exact parameter list. These rules
describe members that way, so they can check an existing mapping and suggest
candidates for a new build (--suggest) even without an R8 mapping.txt.

Rules are intentionally few: each one must be verified against a real client
build before it is trusted.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import audit_obfuscation_mapping as audit

PROFILE_ACTIVITY = "org.telegram.ui.ProfileActivity"
MESSAGE_OBJECT = "org.telegram.messenger.MessageObject"
MESSAGES_CONTROLLER = "org.telegram.messenger.MessagesController"

FIELD_DECL = re.compile(
    r"^ {0,4}(?P<mods>(?:(?:public|protected|private|static|final|volatile|transient|synthetic)\s+)+)"
    r"(?P<type>[A-Za-z_$][\w$.]*(?:<[^;=]*?>)?(?:\[\])?)\s+"
    r"(?P<name>[A-Za-z_$][\w$]*)\s*(?:=|;)",
)

METHOD_DECL = re.compile(
    r"^ {0,4}(?P<mods>(?:(?:public|protected|private|static|final|synchronized|native|abstract)\s+)+)"
    r"(?P<ret>[A-Za-z_$][\w$.]*(?:<[^;()]*>)?(?:\[\])?)\s+"
    r"(?P<name>[A-Za-z_$][\w$]*)\s*\((?P<params>[^)]*)\)",
    re.MULTILINE,
)

RENAMED = re.compile(r"/\* renamed from: ([\w$]+)")


@dataclass(frozen=True)
class FieldRule:
    class_name: str
    member: str
    kind: str  # arg_with_string | assigned_from_string | unique_type
    value: str
    field_type: str | None = None


@dataclass(frozen=True)
class MethodRule:
    class_name: str
    member: str
    static: bool
    params: tuple[str, ...]
    returns_class: str | None = None


@dataclass(frozen=True)
class Field:
    dex: str
    java: str
    type: str
    static: bool


@dataclass(frozen=True)
class Problem:
    class_name: str
    member: str
    mapped: str | None
    reason: str
    candidates: tuple[str, ...]


FIELD_RULES = (
    FieldRule(PROFILE_ACTIVITY, "userId", "arg_with_string", "user_id", "long"),
    FieldRule(PROFILE_ACTIVITY, "chatId", "arg_with_string", "chat_id", "long"),
    FieldRule(PROFILE_ACTIVITY, "topicId", "mentioned_with_string", "topic_id", "long"),
    FieldRule(MESSAGE_OBJECT, "messageOwner", "unique_type", "org.telegram.tgnet.TLRPC$Message"),
)

METHOD_RULES = (
    MethodRule(
        MESSAGES_CONTROLLER,
        "markDialogAsRead",
        static=False,
        params=("long", "int", "int", "int", "boolean", "long", "int", "boolean", "int"),
    ),
    MethodRule(
        MESSAGES_CONTROLLER,
        "getInstance",
        static=True,
        params=("int",),
        returns_class=MESSAGES_CONTROLLER,
    ),
)


def parse_fields(source: str) -> list[Field]:
    fields: list[Field] = []
    pending: str | None = None
    for line in source.splitlines():
        renamed = RENAMED.search(line)
        if renamed:
            pending = renamed.group(1)
            continue
        match = FIELD_DECL.match(line)
        if match:
            name = match.group("name")
            fields.append(
                Field(
                    dex=pending or name,
                    java=name,
                    type=match.group("type"),
                    static="static" in match.group("mods"),
                )
            )
            pending = None
            continue
        stripped = line.strip()
        if stripped and not stripped.startswith(("/*", "*", "//", "@")):
            pending = None
    return fields


def parse_methods(source: str) -> list[tuple[str, str, list[str], bool]]:
    methods = []
    for match in METHOD_DECL.finditer(source):
        params = []
        raw = match.group("params").strip()
        if raw:
            for param in raw.split(","):
                param = re.sub(r"@\w+(?:\([^)]*\))?", "", param)
                param = re.sub(r"\bfinal\s+", "", param).strip()
                bits = param.split()
                if len(bits) >= 2:
                    params.append(" ".join(bits[:-1]))
        methods.append(
            (match.group("name"), match.group("ret"), params, "static" in match.group("mods"))
        )
    return methods


def collect_statements(sources: Path, literals: set[str]) -> dict[str, list[str]]:
    keys = {f'"{literal}"': literal for literal in literals}
    found: dict[str, list[str]] = {literal: [] for literal in literals}
    for path in sources.rglob("*.java"):
        try:
            text = path.read_text(errors="replace")
        except OSError:
            continue
        if not any(key in text for key in keys):
            continue
        for statement in re.split(r"[;{}]", text):
            for key, literal in keys.items():
                if key in statement:
                    found[literal].append(statement)
    return found


def resolve_type(mapping: dict, logical: str) -> str:
    entry = mapping.get("mappings", {}).get(logical)
    if entry:
        return entry["obfuscated"].rsplit(".", 1)[-1]
    outer, separator, inner = logical.rpartition("$")
    if separator:
        return outer.rsplit(".", 1)[-1] + "." + inner
    return logical.rsplit(".", 1)[-1]


def type_matches(actual: str, expected: str) -> bool:
    return actual == expected or actual.endswith("." + expected)


def class_source(sources: Path, mapping: dict, logical: str) -> str:
    obfuscated = mapping.get("mappings", {}).get(logical, {}).get("obfuscated", logical)
    path = audit.source_path(sources, obfuscated)
    if not path.is_file():
        raise FileNotFoundError(f"missing source for {logical} -> {obfuscated} ({path})")
    return path.read_text(errors="replace")


def field_candidates(
    mapping: dict,
    sources: Path,
    rule: FieldRule,
    statements: dict[str, list[str]],
) -> list[str]:
    source = class_source(sources, mapping, rule.class_name)
    fields = parse_fields(source)

    if rule.kind == "unique_type":
        expected = resolve_type(mapping, rule.value)
        return [field.dex for field in fields if not field.static and type_matches(field.type, expected)]

    declared = {}
    for field in fields:
        declared[field.java] = field
        declared.setdefault(field.dex, field)

    identifiers: set[str] = set()
    if rule.kind == "arg_with_string":
        literal = f'"{rule.value}"'
        for statement in statements.get(rule.value, []):
            for arguments in re.findall(r"\(([^()]*)\)", statement):
                if literal in arguments:
                    identifiers.update(re.findall(r"\.\s*([A-Za-z_$][\w$]*)", arguments))
    elif rule.kind == "assigned_from_string":
        for statement in statements.get(rule.value, []):
            identifiers.update(re.findall(r"\b([A-Za-z_$][\w$]*)\s*=", statement))
    elif rule.kind == "mentioned_with_string":
        for statement in statements.get(rule.value, []):
            identifiers.update(re.findall(r"\b([A-Za-z_$][\w$]*)\b", statement))
    else:
        raise ValueError(f"unknown field rule: {rule.kind}")

    candidates = {
        declared[name].dex
        for name in identifiers
        if name in declared
        and (rule.field_type is None or declared[name].type == rule.field_type)
    }
    return sorted(candidates)


def method_candidates(mapping: dict, sources: Path, rule: MethodRule) -> list[str]:
    source = class_source(sources, mapping, rule.class_name)
    expected_return = resolve_type(mapping, rule.returns_class) if rule.returns_class else None
    candidates = []
    for name, returns, params, static in parse_methods(source):
        if static != rule.static or params != list(rule.params):
            continue
        if expected_return and not type_matches(returns, expected_return):
            continue
        candidates.append(name)
    return sorted(candidates)


def evaluate(mapping: dict, sources: Path) -> list[Problem]:
    literals = {rule.value for rule in FIELD_RULES if rule.kind != "unique_type"}
    statements = collect_statements(sources, literals)
    problems: list[Problem] = []
    entries = mapping.get("mappings", {})

    for rule in FIELD_RULES:
        try:
            candidates = field_candidates(mapping, sources, rule, statements)
        except FileNotFoundError as error:
            problems.append(Problem(rule.class_name, rule.member, None, str(error), ()))
            continue
        entry = entries.get(rule.class_name, {}).get("fields", {}).get(rule.member)
        mapped = entry["obfuscated"] if entry else None
        if mapped is None:
            problems.append(Problem(rule.class_name, rule.member, None, "not mapped", tuple(candidates)))
        elif mapped not in candidates:
            problems.append(
                Problem(rule.class_name, rule.member, mapped, rule.kind, tuple(candidates))
            )

    for rule in METHOD_RULES:
        try:
            candidates = method_candidates(mapping, sources, rule)
        except FileNotFoundError as error:
            problems.append(Problem(rule.class_name, rule.member, None, str(error), ()))
            continue
        entry = entries.get(rule.class_name, {}).get("methods", {}).get(rule.member)
        mapped = entry["obfuscated"] if entry else None
        if mapped is None:
            problems.append(Problem(rule.class_name, rule.member, None, "not mapped", tuple(candidates)))
        elif mapped not in candidates:
            problems.append(
                Problem(rule.class_name, rule.member, mapped, "signature", tuple(candidates))
            )

    return problems


def suggest(mapping: dict, sources: Path) -> None:
    literals = {rule.value for rule in FIELD_RULES if rule.kind != "unique_type"}
    statements = collect_statements(sources, literals)
    for rule in FIELD_RULES:
        candidates = field_candidates(mapping, sources, rule, statements)
        rendered = ", ".join(candidates) or "none"
        print(f"SUGGEST {rule.class_name}.{rule.member}: {rendered}")
    for rule in METHOD_RULES:
        candidates = method_candidates(mapping, sources, rule)
        rendered = ", ".join(candidates) or "none"
        print(f"SUGGEST {rule.class_name}.{rule.member}: {rendered}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mapping", type=Path, help="mapping JSON")
    parser.add_argument("sources", type=Path, help="JADX sources directory")
    parser.add_argument("--suggest", action="store_true", help="print candidates instead of checking")
    args = parser.parse_args()

    if not args.sources.is_dir():
        parser.error(f"sources directory does not exist: {args.sources}")

    with args.mapping.open() as file:
        mapping = json.load(file)

    if args.suggest:
        suggest(mapping, args.sources)
        return 0

    problems = evaluate(mapping, args.sources)
    for problem in problems:
        candidates = ", ".join(problem.candidates) or "none"
        print(
            f"FAIL {problem.class_name}.{problem.member} -> {problem.mapped or '-'} "
            f"({problem.reason}; candidates: {candidates})"
        )
    checked = len(FIELD_RULES) + len(METHOD_RULES)
    print(f"Checked {checked} structural rules; {len(problems)} failed.")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
