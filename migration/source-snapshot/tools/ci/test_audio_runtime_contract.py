from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "source-overlay" / "app" / "src" / "main"


class AudioRuntimeContractTests(unittest.TestCase):
    def read_app(self, relative):
        return (APP / relative).read_text(encoding="utf-8")

    def test_microphone_is_owner_started_and_uses_one_shared_16khz_stream(self):
        manifest = self.read_app("AndroidManifest.xml")
        service = self.read_app("java/com/deadshot/ai/core/audio/DeadshotAudioCaptureService.kt")
        controller = self.read_app("java/com/deadshot/ai/core/audio/AudioCaptureController.kt")
        self.assertIn("android.permission.RECORD_AUDIO", manifest)
        self.assertIn('foregroundServiceType="microphone"', manifest)
        self.assertIn("SAMPLE_RATE = 16_000", service)
        self.assertIn("FRAME_SAMPLES = 1_600", service)
        self.assertIn("AudioFrameBus.publish", service)
        self.assertIn("StateFlow<Boolean>", controller)
        self.assertIn("startForegroundService(intent)", controller)
        self.assertNotIn("RECEIVE_BOOT_COMPLETED", manifest)
        self.assertNotIn("ACTION_BOOT_COMPLETED", service)

    def test_always_ready_wake_word_holds_partial_cpu_wake_lock_and_releases_it(self):
        manifest = self.read_app("AndroidManifest.xml")
        service = self.read_app("java/com/deadshot/ai/core/audio/DeadshotAudioCaptureService.kt")
        self.assertIn("android.permission.WAKE_LOCK", manifest)
        self.assertIn("PowerManager.PARTIAL_WAKE_LOCK", service)
        self.assertIn('"$packageName:DeadshotWakeWord"', service)
        self.assertIn("private fun acquireCpuWakeLock()", service)
        self.assertIn("private fun releaseCpuWakeLock()", service)
        self.assertIn("acquireCpuWakeLock()", service)
        self.assertIn("releaseCpuWakeLock()", service)
        self.assertIn("setReferenceCounted(false)", service)
        self.assertIn("releaseCpuWakeLock()", service[service.index("private fun failService"):service.index("private fun startMicrophoneForeground")])
        finally_start = service.index("finally {")
        finally_end = service.index('}, "Deadshot-AudioCapture")', finally_start)
        self.assertIn("releaseCpuWakeLock()", service[finally_start:finally_end])
        self.assertIn("releaseCpuWakeLock()", service[service.index("@Synchronized private fun stopCapture"):service.index("override fun onDestroy")])

    def test_recorder_status_changes_only_after_android_starts_recording(self):
        service = self.read_app("java/com/deadshot/ai/core/audio/DeadshotAudioCaptureService.kt")
        start = service.index("audioRecord.startRecording()")
        recording_state = service.index("audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING")
        active = service.index("AudioCaptureController.markActive(true)", recording_state)
        self.assertLess(start, recording_state)
        self.assertLess(recording_state, active)
        self.assertIn("failService(", service)
        self.assertIn("AudioUiStateStore.error(", service)
        self.assertIn("captureErrorReported", service)

    def test_voice_model_weights_are_bundled_and_installed_on_first_opt_in(self):
        main = (APP / "java/com/deadshot/ai/MainActivity.kt").read_text(encoding="utf-8")
        factory = self.read_app("java/com/deadshot/ai/core/audio/DeadshotAudioSessionFactory.kt")
        asr = self.read_app("java/com/deadshot/ai/core/audio/OfflineAsrRuntime.kt")
        installer = self.read_app("java/com/deadshot/ai/core/audio/AudioModelPackInstaller.kt")
        self.assertIn("Enable Always-Ready Wake Word?", main)
        self.assertIn("always_ready_voice_enabled", main)
        self.assertIn("installBundledModel()", factory)
        self.assertIn("installWakeWordPack()", factory)
        self.assertIn("installSileroVadPack()", factory)
        self.assertIn("audio/models/whisper-tiny/", asr)
        self.assertIn("audio/models/wake-word/deadshot-en/", installer)
        self.assertNotIn("runtime.offlineAsr.downloadModel()", main)
        self.assertNotIn("DOWNLOAD & INSTALL WHISPER TINY", main)
        self.assertNotIn("DOWNLOAD & INSTALL WAKE WORD", main)

    def test_deadshot_kws_is_generated_from_pinned_bpe_and_runtime_uses_verified_file(self):
        catalog = self.read_app("java/com/deadshot/ai/core/audio/AudioModelPackCatalog.kt")
        installer = self.read_app("java/com/deadshot/ai/core/audio/AudioModelPackInstaller.kt")
        spotter = self.read_app("java/com/deadshot/ai/core/audio/SherpaWakeWordProcessor.kt")
        generator = (ROOT / "tools/ci/generate_deadshot_keywords.py").read_text(encoding="utf-8")
        self.assertIn("f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a", generator)
        self.assertIn("SentencePieceProcessor(model_file=str(bpe_path))", generator)
        self.assertIn("isExpectedDeadshotBpeKeywordFile", installer)
        self.assertIn("spotter.createStream()", spotter)
        self.assertNotIn('createStream("deadshot")', spotter)
        self.assertIn("wakeWord", catalog)

    def test_silero_is_hash_pinned_optional_and_keeps_shared_stream_fallback(self):
        catalog = self.read_app("java/com/deadshot/ai/core/audio/AudioModelPackCatalog.kt")
        installer = self.read_app("java/com/deadshot/ai/core/audio/AudioModelPackInstaller.kt")
        factory = self.read_app("java/com/deadshot/ai/core/audio/DeadshotAudioSessionFactory.kt")
        self.assertIn("9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6", catalog)
        self.assertIn("installSileroVadPack()", installer)
        self.assertIn("installedSileroVadModelOrNull()", factory)
        self.assertIn("SileroVadCommandTranscriber", factory)
        self.assertIn("SharedStreamCommandTranscriber", factory)
        self.assertIn("MAX_COMMAND_CAPTURE_SECONDS = 20L", factory)
        self.assertIn("completeCommand()", factory)

    def test_shared_audio_routes_transcripts_and_sound_events_to_master_brain(self):
        factory = self.read_app("java/com/deadshot/ai/core/audio/DeadshotAudioSessionFactory.kt")
        coordinator = self.read_app("java/com/deadshot/ai/core/audio/AudioIntelligenceCoordinator.kt")
        ui_store = self.read_app("java/com/deadshot/ai/core/audio/AudioUiStateStore.kt")
        self.assertIn("brain.generate(", factory)
        self.assertIn("ModelRequest(", factory)
        self.assertIn("DeviceOwnerCommandParser.parseAfterWake", factory)
        self.assertIn("DataSensitivity.CONFIDENTIAL", factory)
        self.assertIn("AudioUiStateStore.transcript", factory)
        self.assertIn("AudioUiStateStore.environmentalEvent", factory)
        self.assertIn("awaitingCommand", coordinator)
        self.assertIn("if (!awaitingCommand)", coordinator)
        self.assertIn("consumePendingEvents()", ui_store)
        self.assertIn("MAX_RETAINED_EVENTS", ui_store)

    def test_orb_exposes_distinct_state_profiles(self):
        orb = (ROOT / "source-overlay/app/src/main/java/com/deadshot/ai/DeadshotOrb.kt").read_text(encoding="utf-8")
        tests = (ROOT / "source-overlay/app/src/test/java/com/deadshot/ai/DeadshotOrbMotionTest.kt").read_text(encoding="utf-8")
        for state in ("LISTEN", "THINK", "SPEAK", "ERROR"):
            self.assertIn(state, orb)
        self.assertIn("DeadshotOrbMotionTest", tests)
        self.assertIn("allRuntimeStatesHaveDistinctOrbMotionProfiles", tests)
        self.assertIn("orbMotionProfile", tests)
        self.assertNotIn("deadshot_orb10", orb)


if __name__ == "__main__":
    unittest.main()
