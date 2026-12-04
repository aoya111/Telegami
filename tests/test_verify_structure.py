import contextlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import verify_structure

PROFILE = """\
package org.telegram.ui;

public class ProfileActivity {
    /* renamed from: e1 */
    public long f34736e1;

    /* renamed from: f1 */
    public long f34744f1;

    /* renamed from: g1 */
    public long f34751g1;

    /* renamed from: s1 */
    public boolean f34833s1;

    public void onCreate() {
        TLRPC.Message message = null;
        this.f34751g1 = this.arguments.getLong("topic_id", 0L);
        this.f34833s1 = this.arguments.getBoolean("my_profile", false);
    }
}
"""

CALLER = """\
class Caller {
    void send(ProfileActivity profileActivity, Bundle bundle) {
        bundle.putLong("chat_id", profileActivity.f34744f1);
        bundle.putLong("user_id", profileActivity.f34736e1);
    }
}
"""

MESSAGE_OBJECT = """\
public class mj {
    /* renamed from: k */
    public TLRPC.Message f17773k;
}
"""

CONTROLLER = """\
public class wp {
    public static wp s1(int i) {
        return null;
    }

    public final void j3(final long j, final int i, int i2, final int i3, boolean z,
            final long j2, int i4, final boolean z2, int i5) {
    }
}
"""

MAPPING = {
    "mappings": {
        "org.telegram.ui.ProfileActivity": {
            "obfuscated": "org.telegram.ui.ProfileActivity",
            "fields": {
                "userId": {"obfuscated": "e1"},
                "chatId": {"obfuscated": "f1"},
                "topicId": {"obfuscated": "g1"},
                "myProfile": {"obfuscated": "s1"},
            },
        },
        "org.telegram.messenger.MessageObject": {
            "obfuscated": "mj",
            "fields": {"messageOwner": {"obfuscated": "k"}},
        },
        "org.telegram.messenger.MessagesController": {
            "obfuscated": "wp",
            "methods": {
                "markDialogAsRead": {"obfuscated": "j3"},
                "getInstance": {"obfuscated": "s1"},
            },
        },
    }
}


class StructureTest(unittest.TestCase):
    def setUp(self):
        self.tempdir = tempfile.TemporaryDirectory()
        self.addCleanup(self.tempdir.cleanup)
        self.sources = Path(self.tempdir.name)
        files = {
            "org/telegram/ui/ProfileActivity.java": PROFILE,
            "Caller.java": CALLER,
            "defpackage/mj.java": MESSAGE_OBJECT,
            "defpackage/wp.java": CONTROLLER,
        }
        for name, content in files.items():
            path = self.sources / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content)

    def test_passes_current_mapping(self):
        self.assertEqual(verify_structure.evaluate(MAPPING, self.sources), [])

    def test_reports_wrong_field(self):
        mapping = json.loads(json.dumps(MAPPING))
        mapping["mappings"]["org.telegram.ui.ProfileActivity"]["fields"]["chatId"]["obfuscated"] = "f2"
        problems = verify_structure.evaluate(mapping, self.sources)
        self.assertEqual(len(problems), 1)
        self.assertEqual(problems[0].member, "chatId")
        self.assertIn("f1", problems[0].candidates)

    def test_reports_missing_member(self):
        mapping = json.loads(json.dumps(MAPPING))
        del mapping["mappings"]["org.telegram.ui.ProfileActivity"]["fields"]["userId"]
        problems = verify_structure.evaluate(mapping, self.sources)
        self.assertEqual(len(problems), 1)
        self.assertEqual(problems[0].reason, "not mapped")

    def test_suggests_names(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            verify_structure.suggest(MAPPING, self.sources)
        text = output.getvalue()
        self.assertIn("ProfileActivity.userId: e1", text)
        self.assertIn("ProfileActivity.chatId: f1", text)
        self.assertIn("MessageObject.messageOwner: k", text)
        self.assertIn("MessagesController.markDialogAsRead: j3", text)

    def test_ignores_local_variables(self):
        fields = verify_structure.parse_fields(PROFILE)
        names = {field.dex for field in fields}
        self.assertIn("e1", names)
        self.assertNotIn("message", names)


if __name__ == "__main__":
    unittest.main()
