import tempfile
import unittest
from pathlib import Path

from universal_project import validate_android_entry_points


class AndroidEntryPointValidationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.project = Path(self.temp.name)
        self.main = self.project / "app" / "src" / "main"
        (self.main / "res" / "xml").mkdir(parents=True)
        (self.main / "AndroidManifest.xml").write_text(self.valid_manifest(), encoding="utf-8")
        (self.main / "res" / "xml" / "deadshot_accessibility_service.xml").write_text(
            self.valid_service_config(), encoding="utf-8"
        )

    def tearDown(self):
        self.temp.cleanup()

    def valid_manifest(self):
        return """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
          <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />
          <application>
            <activity android:name="com.deadshot.ai.MainActivity" android:exported="true">
              <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
              </intent-filter>
            </activity>
            <service android:name="com.deadshot.ai.core.device.DeadshotAccessibilityService"
              android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE" android:exported="true">
              <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService" />
              </intent-filter>
              <meta-data android:name="android.accessibilityservice"
                android:resource="@xml/deadshot_accessibility_service" />
            </service>
            <service android:name="com.deadshot.ai.core.device.OneShotScreenCaptureService"
              android:exported="false" android:foregroundServiceType="mediaProjection" />
          </application>
        </manifest>"""

    def valid_service_config(self):
        return """<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
          android:canRetrieveWindowContent="true" android:canPerformGestures="true" />"""

    def test_valid_launcher_and_accessibility_declaration_pass(self):
        validate_android_entry_points(self.project)

    def test_missing_launcher_intent_fails(self):
        path = self.main / "AndroidManifest.xml"
        path.write_text(self.valid_manifest().replace(
            '<category android:name="android.intent.category.LAUNCHER" />', ''
        ), encoding="utf-8")
        with self.assertRaises(SystemExit):
            validate_android_entry_points(self.project)

    def test_unprotected_service_fails(self):
        path = self.main / "AndroidManifest.xml"
        path.write_text(self.valid_manifest().replace(
            'android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"', ''
        ), encoding="utf-8")
        with self.assertRaises(SystemExit):
            validate_android_entry_points(self.project)

    def test_missing_media_projection_permission_fails(self):
        path = self.main / "AndroidManifest.xml"
        path.write_text(self.valid_manifest().replace(
            '<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />', ''
        ), encoding="utf-8")
        with self.assertRaises(SystemExit):
            validate_android_entry_points(self.project)

    def test_missing_or_exported_screen_capture_service_fails(self):
        path = self.main / "AndroidManifest.xml"
        manifest = self.valid_manifest()
        path.write_text(manifest.replace(
            '<service android:name="com.deadshot.ai.core.device.OneShotScreenCaptureService"\n'
            '              android:exported="false" android:foregroundServiceType="mediaProjection" />', ''
        ), encoding="utf-8")
        with self.assertRaises(SystemExit):
            validate_android_entry_points(self.project)

        path.write_text(self.valid_manifest().replace(
            'android:exported="false" android:foregroundServiceType="mediaProjection"',
            'android:exported="true" android:foregroundServiceType="mediaProjection"'
        ), encoding="utf-8")
        with self.assertRaises(SystemExit):
            validate_android_entry_points(self.project)

    def test_missing_gesture_capability_fails(self):
        path = self.main / "res" / "xml" / "deadshot_accessibility_service.xml"
        path.write_text(self.valid_service_config().replace(
            'android:canPerformGestures="true"', 'android:canPerformGestures="false"'
        ), encoding="utf-8")
        with self.assertRaises(SystemExit):
            validate_android_entry_points(self.project)


if __name__ == "__main__":
    unittest.main()
