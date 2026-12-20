import hashlib
import importlib.util
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("bundle_qwen_vision_projector.py")
SPEC = importlib.util.spec_from_file_location("bundle_qwen_vision_projector", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(MODULE)


class QwenVisionProjectorBundleTests(unittest.TestCase):
    def test_accepts_valid_gguf_projector_with_pinned_digest(self):
        payload = b"GGUF" + b"deadshot-test-vision-projector"
        expected = hashlib.sha256(payload).hexdigest()
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "projector.gguf"
            path.write_bytes(payload)
            result = MODULE.verify_projector(path, expected, len(payload), len(payload))
        self.assertEqual(len(payload), result["size_bytes"])
        self.assertEqual(expected, result["sha256"])

    def test_rejects_wrong_gguf_header(self):
        payload = b"NOPE" + b"test"
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "bad.gguf"
            path.write_bytes(payload)
            with self.assertRaisesRegex(RuntimeError, "GGUF header"):
                MODULE.verify_projector(path, hashlib.sha256(payload).hexdigest(), len(payload), len(payload))

    def test_rejects_wrong_sha256(self):
        payload = b"GGUF" + b"test"
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "bad-sha.gguf"
            path.write_bytes(payload)
            with self.assertRaisesRegex(RuntimeError, "SHA-256 mismatch"):
                MODULE.verify_projector(path, "0" * 64, len(payload), len(payload))

    def test_rejects_out_of_range_file_size(self):
        payload = b"GGUF" + b"short"
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "small.gguf"
            path.write_bytes(payload)
            with self.assertRaisesRegex(RuntimeError, "outside the pinned range"):
                MODULE.verify_projector(path, hashlib.sha256(payload).hexdigest(), len(payload) + 1, len(payload) + 2)


if __name__ == "__main__":
    unittest.main()
