import json
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "source-overlay" / "app" / "src" / "main"


class VisualIdentityAssetTests(unittest.TestCase):
    def test_selected_launcher_logo_is_present_and_used(self):
        logo = APP / "res" / "drawable-nodpi" / "deadshot_logo4.jpg"
        self.assertTrue(logo.is_file())
        self.assertTrue(logo.read_bytes().startswith(bytes.fromhex("ffd8ff")))
        launcher = APP / "res" / "mipmap-anydpi-v26" / "ic_launcher.xml"
        foreground = APP / "res" / "drawable" / "deadshot_launcher_foreground.xml"
        self.assertIn("@drawable/deadshot_logo4", launcher.read_text(encoding="utf-8"))
        self.assertIn("@drawable/deadshot_logo4", foreground.read_text(encoding="utf-8"))

    def test_latest_user_approved_visual_direction_is_recorded(self):
        manifest = APP / "assets" / "ui" / "deadshot_visual_identity.json"
        identity = json.loads(manifest.read_text(encoding="utf-8"))
        self.assertEqual("FINAL_USER_APPROVED_VISUAL_DIRECTION", identity["decision_status"])
        visual = identity["visual_identity"]
        self.assertIn("spiral", visual["ai_orb"]["selected"].lower())
        self.assertEqual(["IDLE", "LISTENING", "THINKING", "SPEAKING", "PROCESSING", "ERROR"],
                         visual["ai_orb"]["interaction_states"])
        self.assertEqual(["Home", "History", "Studio", "Security"], visual["home_layout"]["bottom_navigation"])

    def test_spiral_orb_is_native_and_no_legacy_orb_bitmap_is_used(self):
        source = (APP / "java" / "com" / "deadshot" / "ai" / "DeadshotOrb.kt").read_text(encoding="utf-8")
        self.assertIn("Canvas(", source)
        self.assertIn("drawArc", source)
        self.assertIn("drawPath", source)
        self.assertIn("rotate(", source)
        self.assertIn("semantics", source)
        self.assertNotIn("R.drawable.deadshot_orb10", source)

    def test_home_is_a_real_compose_destination_with_talk_and_status_controls(self):
        home = (APP / "java" / "com" / "deadshot" / "ai" / "DeadshotHomeScreen.kt").read_text(encoding="utf-8")
        main = (APP / "java" / "com" / "deadshot" / "ai" / "MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn("DeadshotHomeScreen(", home)
        self.assertIn("Tap to Talk", home)
        self.assertIn("AudioUiStateStore.state", home)
        self.assertIn('composable("home")', main)
        self.assertIn('startDestination = "home"', main)


if __name__ == "__main__":
    unittest.main()
