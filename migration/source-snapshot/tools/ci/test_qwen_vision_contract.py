from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[2]
OVERLAY = ROOT / "source-overlay"


class QwenVisionIntegrationContractTests(unittest.TestCase):
    def read(self, relative):
        return (OVERLAY / relative).read_text(encoding="utf-8")

    def test_screen_capture_is_one_shot_and_non_exported(self):
        manifest = self.read("app/src/main/AndroidManifest.xml")
        self.assertIn('android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION', manifest)
        self.assertIn('android:name="com.deadshot.ai.core.device.OneShotScreenCaptureService"', manifest)
        self.assertIn('android:exported="false"', manifest)
        self.assertIn('android:foregroundServiceType="mediaProjection"', manifest)

    def test_local_multimodal_runtime_builds_mtmd(self):
        cmake = self.read("app/src/main/cpp/CMakeLists.txt")
        cpp = self.read("app/src/main/cpp/ai_chat.cpp")
        self.assertIn("set(LLAMA_BUILD_MTMD ON CACHE BOOL", cmake)
        self.assertIn("    mtmd", cmake)
        self.assertIn("Java_com_deadshot_ai_core_providers_QwenVisionNative_initializeProjector", cpp)
        self.assertIn("Java_com_deadshot_ai_core_providers_QwenVisionNative_processImagePrompt", cpp)

    def test_image_payload_is_bounded_and_jpeg_only(self):
        models = self.read("app/src/main/java/com/deadshot/ai/core/brain/BrainModels.kt")
        self.assertIn('require(mimeType == "image/jpeg")', models)
        self.assertIn("const val MAX_BYTES: Int = 2 * 1024 * 1024", models)

    def test_auto_image_routing_stays_local_and_confidential_never_cloud(self):
        router = self.read("app/src/main/java/com/deadshot/ai/core/brain/ModelRouter.kt")
        self.assertIn("ProviderMode.LOCAL_ONLY", router)
        self.assertIn("ProviderMode.CLOUD_ONLY", router)
        self.assertIn("request.image == null || provider.isLocal", router)
        self.assertIn("DataSensitivity.CONFIDENTIAL -> provider.isLocal", router)

    def test_screen_vision_is_owner_triggered_and_local_only(self):
        card = self.read("app/src/main/java/com/deadshot/ai/OneShotScreenVisionCard.kt")
        self.assertIn("ProviderMode.LOCAL_ONLY", card)
        self.assertNotIn("ProviderMode.CLOUD_ONLY", card)
        self.assertIn("captureLauncher.launch(projectionManager.createScreenCaptureIntent())", card)
        self.assertIn("CAPTURE SCREEN ONCE", card)
        self.assertIn("ANALYZE LOCALLY WITH QWEN", card)
        self.assertIn("no continuous recording", card)
        self.assertIn("capturedBytes?.fill(0)", card)

    def test_security_screen_uses_one_master_brain_and_vision_setup_action(self):
        main = self.read("app/src/main/java/com/deadshot/ai/MainActivity.kt")
        card = self.read("app/src/main/java/com/deadshot/ai/OneShotScreenVisionCard.kt")
        settings = self.read("app/src/main/java/com/deadshot/ai/AiScreens.kt")
        runtime = self.read("app/src/main/java/com/deadshot/ai/core/providers/LocalLlamaRuntime.kt")
        self.assertIn("OneShotScreenVisionCard(runtime = runtime", main)
        self.assertIn("downloadQwen35MasterBrainBundle()", settings)
        self.assertIn("suspend fun downloadQwen35MasterBrainBundle()", runtime)
        self.assertIn("installBundledQwen35VisionProjector()", runtime)
        self.assertIn("bundled in the APK", card)
        self.assertNotIn("downloadQwen35VisionProjector()", card)
        self.assertNotIn("projectorRefreshToken", card)

    def test_offline_apk_bundles_text_master_brain_and_vision_projector(self):
        gradle = self.read("app/build.gradle.kts")
        verifier = (ROOT / "tools/ci/verify_apk.py").read_text(encoding="utf-8")
        runtime = self.read("app/src/main/java/com/deadshot/ai/core/providers/LocalLlamaRuntime.kt")
        bundler = (ROOT / "tools/ci/bundle_qwen_vision_projector.py").read_text(encoding="utf-8")
        self.assertIn('abiFilters += listOf("arm64-v8a")', gradle)
        self.assertIn('BUNDLED_GGUF_ALLOWLIST', verifier)
        self.assertIn('assets/models/mmproj-Qwen3.5-2B-Q8_0.gguf', verifier)
        self.assertIn('assets/models/qwen3.5-2b-Q4_K_M.gguf', verifier)
        self.assertIn('QWEN_MASTER_BRAIN_SHA256', verifier)
        self.assertIn('projector_record = next(', verifier)
        self.assertIn('indexed_model_bytes != int(model_manifest.get("total_size_bytes", -1))', verifier)
        self.assertIn('appContext.assets.open(QWEN_VISION_PROJECTOR_ASSET)', runtime)
        self.assertNotIn('QWEN_VISION_PROJECTOR_URL', runtime)
        self.assertNotIn('downloadQwen35VisionProjector', runtime)
        self.assertIn('master brain', bundler.lower())
        text_bundler = (ROOT / "tools/ci/bundle_model_assets.py").read_text(encoding="utf-8")
        self.assertIn("QWEN_SHA256", text_bundler)
        self.assertIn("PROJECTOR_SHA256", bundler)
        self.assertIn('assets_are_bundled', bundler)
        self.assertIn('"projector_asset"', bundler)
        self.assertIn('files.append({', bundler)
        self.assertIn('"lib/arm64-v8a/libai-chat.so"', verifier)

    def test_current_root_app_bootstraps_bundled_master_brain_automatically(self):
        repo_root = ROOT if (ROOT / "app").is_dir() else ROOT.parents[1]
        runtime = (repo_root / "app/src/main/java/com/deadshot/ai/core/providers/LocalLlamaRuntime.kt").read_text(encoding="utf-8")
        app_runtime = (repo_root / "app/src/main/java/com/deadshot/ai/DeadshotRuntime.kt").read_text(encoding="utf-8")
        main = (repo_root / "app/src/main/java/com/deadshot/ai/MainActivity.kt").read_text(encoding="utf-8")
        home = (repo_root / "app/src/main/java/com/deadshot/ai/DeadshotHomeScreen.kt").read_text(encoding="utf-8")
        self.assertIn("suspend fun prepareBundledMasterBrain()", runtime)
        self.assertIn('requireAsset("models/$QWEN_FILE_NAME")', runtime)
        self.assertIn("requireAsset(QWEN_VISION_PROJECTOR_ASSET)", runtime)
        self.assertIn("suspend fun prepareOfflineMasterBrain()", app_runtime)
        self.assertIn("runtime.prepareOfflineMasterBrain()", main)
        self.assertIn("OFFLINE CORE · PREPARING AUTOMATICALLY", home)


if __name__ == "__main__":
    unittest.main()
