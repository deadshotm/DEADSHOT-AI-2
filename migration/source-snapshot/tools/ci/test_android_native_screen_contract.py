from pathlib import Path
import unittest


HERE = Path(__file__).resolve()
REPO = next(parent for parent in HERE.parents if (parent / "app" / "build.gradle.kts").is_file())


class AndroidNativeScreenReaderContractTests(unittest.TestCase):
    def read(self, relative):
        return (REPO / relative).read_text(encoding="utf-8")

    def test_screen_capture_requires_android_consent_and_is_one_shot(self):
        manifest = self.read("app/src/main/AndroidManifest.xml")
        service = self.read("app/src/main/java/com/deadshot/ai/core/device/OneShotScreenCaptureService.kt")
        self.assertIn("FOREGROUND_SERVICE_MEDIA_PROJECTION", manifest)
        self.assertIn("OneShotScreenCaptureService", manifest)
        self.assertIn('android:exported="false"', manifest)
        self.assertIn("CAPTURE_DELAY_MS", service)
        self.assertIn("MAX_JPEG_BYTES", service)
        self.assertIn("resultDelivered", service)

    def test_accessibility_is_foreground_and_owner_requested(self):
        manifest = self.read("app/src/main/res/xml/deadshot_accessibility_service.xml")
        service = self.read("app/src/main/java/com/deadshot/ai/core/device/DeadshotAccessibilityService.kt")
        self.assertIn('canRetrieveWindowContent="true"', manifest)
        self.assertIn("inspectVisibleScreenText", service)

    def test_local_screen_analysis_uses_ocr_and_accessibility_text_only(self):
        card = self.read("app/src/main/java/com/deadshot/ai/OneShotScreenVisionCard.kt")
        analyzer = self.read("app/src/main/java/com/deadshot/ai/core/device/NativeScreenTextAnalyzer.kt")
        self.assertIn("READ SCREEN TEXT LOCALLY", card)
        self.assertIn("NativeScreenTextAnalyzer.readScreenText", card)
        self.assertIn("image = null", card)
        self.assertIn("ProviderMode.LOCAL_ONLY", card)
        self.assertIn("TextRecognition.getClient", analyzer)
        self.assertIn("DeadshotAccessibilityService.inspectVisibleScreenText", self.read("app/src/main/java/com/deadshot/ai/core/device/OneShotScreenCaptureService.kt"))
        self.assertIn("ScreenTextContextBuilder.build(accessibilitySnapshot, ocrText)", analyzer)
        self.assertIn("Bengali", card)

    def test_native_llama_runtime_has_no_image_projector_path(self):
        runtime = self.read("app/src/main/java/com/deadshot/ai/core/providers/LocalLlamaRuntime.kt")
        provider = self.read("app/src/main/java/com/deadshot/ai/core/providers/LocalLlamaProvider.kt")
        cmake = self.read("app/src/main/cpp/CMakeLists.txt")
        cpp = self.read("app/src/main/cpp/ai_chat.cpp")
        self.assertNotIn("mmproj", runtime.lower())
        self.assertNotIn("projector", runtime.lower())
        self.assertIn("supportsImages: Boolean = false", provider)
        self.assertNotIn("mtmd", cmake.lower())
        self.assertNotIn("mtmd", cpp.lower())
        self.assertNotIn("QwenVisionNative", cpp)

    def test_mlkit_is_not_bundled_as_an_apk_model(self):
        gradle = self.read("app/build.gradle.kts")
        bundler = self.read("migration/source-snapshot/tools/ci/bundle_model_assets.py")
        verifier = self.read("migration/source-snapshot/tools/ci/verify_apk.py")
        self.assertIn("play-services-mlkit-text-recognition", gradle)
        self.assertNotIn("vision_projector", bundler)
        self.assertIn("projector_entries", verifier)
        self.assertIn("projector_entries or", verifier)

    def test_ci_does_not_download_or_bundle_any_projector(self):
        workflow = self.read(".github/workflows/android-build.yml")
        snapshot_workflow = self.read("migration/source-snapshot/.github/workflows/android-build.yml")
        self.assertNotIn("bundle_qwen_vision_projector.py", workflow)
        self.assertNotIn("bundle_qwen_vision_projector.py", snapshot_workflow)
        self.assertNotIn("projector", workflow.lower())


if __name__ == "__main__":
    unittest.main()
