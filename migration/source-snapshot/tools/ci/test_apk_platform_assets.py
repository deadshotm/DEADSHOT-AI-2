import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
MODULE_PATH = Path(__file__).with_name("verify_apk.py")
SPEC = importlib.util.spec_from_file_location("verify_apk", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
VERIFY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFY)


class NonAndroidSherpaAssetTests(unittest.TestCase):
    def test_detects_root_level_windows_macos_and_linux_payloads(self):
        names = {
            "sherpa-onnx/native/osx-aarch64/libonnxruntime.dylib",
            "sherpa-onnx/native/osx-x64/libsherpa-onnx-jni.dylib",
            "sherpa-onnx/native/win-arm64/onnxruntime.dll",
            "sherpa-onnx/native/win-x64/sherpa-onnx-jni.dll",
            "sherpa-onnx/native/linux-aarch64/libonnxruntime.so",
            "sherpa-onnx/native/linux-x64/libsherpa-onnx-jni.so",
        }
        self.assertEqual(sorted(names), VERIFY.find_non_android_sherpa_assets(names))

    def test_detects_foreign_platform_resources_nested_under_assets(self):
        names = {
            "assets/sherpa-onnx/native/osx-aarch64/libfoo.dylib",
            "assets/vendor/sherpa-onnx/native/win-x64/foobar.dll",
            "assets/sherpa-onnx/native/linux-x64/libonnxruntime.so",
        }
        self.assertEqual(sorted(names), VERIFY.find_non_android_sherpa_assets(names))

    def test_detects_new_non_android_folder_variants(self):
        names = {
            "assets/vendor/sherpa-onnx/native/osx-universal/libfoo.dylib",
            "sherpa-onnx/native/win-x86/foobar.dll",
            "assets/runtime/sherpa-onnx/native/linux-riscv64/libfoo.so",
        }
        self.assertEqual(3, len(VERIFY.find_non_android_sherpa_assets(names)))

    def test_preserves_android_arm64_libraries_and_ordinary_assets(self):
        names = {
            "lib/arm64-v8a/libsherpa-onnx-jni.so",
            "lib/arm64-v8a/libonnxruntime.so",
            "assets/licenses/SHERPA-ONNX-APACHE-2.0-LICENSE.txt",
            "assets/tts/mithi-tiny/onnx/decoder.onnx.gzasset",
        }
        self.assertEqual([], VERIFY.find_non_android_sherpa_assets(names))

    def test_gradle_excludes_nested_sherpa_resources_not_android_abi_libraries(self):
        config = (ROOT / "source-overlay/app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('"sherpa-onnx/native/**"', config)
        self.assertIn('"**/sherpa-onnx/native/**"', config)
        self.assertNotIn('"lib/arm64-v8a/**"', config)


if __name__ == "__main__":
    unittest.main()
