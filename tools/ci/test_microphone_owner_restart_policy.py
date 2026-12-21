from pathlib import Path
import unittest


class MicrophoneOwnerRestartPolicyTest(unittest.TestCase):
    def test_microphone_service_never_restarts_without_an_owner_start(self):
        root = Path(__file__).resolve().parents[2]
        source = root / "app/src/main/java/com/deadshot/ai/core/audio/DeadshotAudioCaptureService.kt"
        text = source.read_text(encoding="utf-8")
        start = text.index("override fun onStartCommand")
        end = text.index("\n    private fun failService", start)
        on_start = text[start:end]

        self.assertIn("return START_NOT_STICKY", on_start)
        self.assertNotIn("return START_STICKY", on_start)
        self.assertIn("Never let Android silently restart a microphone session", on_start)


if __name__ == "__main__":
    unittest.main()
