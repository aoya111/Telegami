import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import update_obfuscation_mapping as mapping_tool

MAPPING_TEXT = """\
# compiler: R8
org.telegram.messenger.Bar -> f:
    void handle(long) -> h
org.telegram.messenger.Foo -> a:
    int count -> b
    void run(long) -> c
    void run(java.lang.String) -> e
    1:1:void Bar.handle(long):1:1 -> d
    1:1:void Bar.handle(long):1:1 -> d
"""


class ParseMappingTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tempdir = tempfile.TemporaryDirectory()
        self.path = Path(self.tempdir.name) / "mapping.txt"
        self.path.write_text(MAPPING_TEXT)
        self.classes, self.simple_index = mapping_tool.parse_mapping(self.path)

    def tearDown(self) -> None:
        self.tempdir.cleanup()

    def test_reads_class_and_field_names(self) -> None:
        foo = self.classes["org.telegram.messenger.Foo"]
        self.assertEqual(foo.obfuscated, "a")
        self.assertEqual(foo.fields["count"], "b")

    def test_keeps_overloads(self) -> None:
        run = self.classes["org.telegram.messenger.Foo"].methods["run"]
        self.assertEqual({c.obfuscated for c in run}, {"c", "e"})
        self.assertEqual({c.args for c in run}, {("long",), ("java.lang.String",)})

    def test_attaches_inline_frames_to_named_class_without_dupes(self) -> None:
        handle = self.classes["org.telegram.messenger.Bar"].methods["handle"]
        self.assertEqual([c.obfuscated for c in handle], ["h", "d"])
        self.assertEqual(self.simple_index["Bar"], ["org.telegram.messenger.Bar"])


class PickMethodTest(unittest.TestCase):
    def setUp(self) -> None:
        self.candidates = [
            mapping_tool.MethodInfo(args=("long",), obfuscated="c"),
            mapping_tool.MethodInfo(args=("java.lang.String",), obfuscated="e"),
        ]

    def test_single_candidate_needs_no_hint(self) -> None:
        chosen, warning = mapping_tool.pick_method("Foo", "x", [self.candidates[0]], None, None)
        self.assertEqual(chosen.obfuscated, "c")
        self.assertIsNone(warning)

    def test_hint_selects_overload(self) -> None:
        chosen, warning = mapping_tool.pick_method("Foo", "run", self.candidates, "void (java.lang.String)", None)
        self.assertEqual(chosen.obfuscated, "e")
        self.assertIsNone(warning)

    def test_desired_descriptor_wins(self) -> None:
        chosen, warning = mapping_tool.pick_method("Foo", "run", self.candidates, None, ("long",))
        self.assertEqual(chosen.obfuscated, "c")
        self.assertIsNone(warning)

    def test_ambiguous_falls_back_with_warning(self) -> None:
        chosen, warning = mapping_tool.pick_method("Foo", "run", self.candidates, None, None)
        self.assertEqual(chosen.obfuscated, "c")
        self.assertIn("ambiguous", warning)

    def test_matches_types_ignores_packages(self) -> None:
        self.assertTrue(mapping_tool.matches_types(("java.lang.Long", "String"), ("long", "java.lang.String")))
        self.assertFalse(mapping_tool.matches_types(("long",), ("long", "long")))


class MergeMappingTest(unittest.TestCase):
    def test_keeps_known_members_and_reports_ambiguity(self) -> None:
        existing = {
            "variant": "test",
            "package_name": "org.telegram.messenger",
            "version": "1.0",
            "mappings": {
                "org.telegram.messenger.Foo": {
                    "fields": {"count": {"hint": None, "obfuscated": "b"}},
                    "methods": {"run": {"hint": None, "obfuscated": "c"}},
                    "hint": None,
                    "obfuscated": "a",
                }
            },
        }
        with tempfile.TemporaryDirectory() as tempdir:
            path = Path(tempdir) / "mapping.txt"
            path.write_text(MAPPING_TEXT)
            classes, _ = mapping_tool.parse_mapping(path)
            report: list[dict] = []
            merged, warnings = mapping_tool.merge_mapping(existing, classes, {}, {}, report=report)

        foo = merged["mappings"]["org.telegram.messenger.Foo"]
        self.assertEqual(foo["obfuscated"], "a")
        self.assertEqual(foo["fields"]["count"]["obfuscated"], "b")
        self.assertEqual(foo["methods"]["run"]["obfuscated"], "c")
        self.assertTrue(any("ambiguous" in warning for warning in warnings))
        self.assertTrue(report)


if __name__ == "__main__":
    unittest.main()
